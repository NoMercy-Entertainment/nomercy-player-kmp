// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import org.junit.Assume.assumeTrue
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import tv.nomercy.player.core.natives.libmpv.property
import kotlin.test.Test
import kotlin.test.assertTrue

// The library the player loads on Windows says how it was configured. A GPL build
// put back into the lock file fails here, on the machine that would ship it.
class MpvPayloadLicenceTest {
	@Test
	fun theWindowsLibmpvIsTheLgplBuild() {
		assumeTrue("the pin is for Windows", System.getProperty("os.name").startsWith("Windows"))
		assumeLibMpv()

		val mpv: LibMpv = LibMpv.load()
		val handle: MpvHandle = checkNotNull(mpv.mpv_create()) { "mpv_create returned null" }
		try {
			check(mpv.mpv_initialize(handle) >= 0) { "libmpv would not initialize" }
			val configuration: String = mpv.property(handle, "mpv-configuration").orEmpty()

			println("mpv ${mpv.property(handle, "mpv-version")}, ffmpeg ${mpv.property(handle, "ffmpeg-version")}")
			assertTrue("-Dgpl=false" in configuration, "libmpv was not built as LGPL: $configuration")
		} finally {
			mpv.mpv_terminate_destroy(handle)
		}
	}
}
