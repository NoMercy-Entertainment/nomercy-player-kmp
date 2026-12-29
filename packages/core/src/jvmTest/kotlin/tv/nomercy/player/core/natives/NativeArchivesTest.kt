// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.natives

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

// Which payloads this library can actually get hold of.
//
// The catalogue published libVLC for the two desktop platforms and libass for
// none of them, on any operating system. Every consequence of that was silent:
// AssRenderers fell through to a plain "ass" lookup plus a few Homebrew and
// Linux paths, found nothing on Windows, and returned null — so a styled .ass
// track drew no text at all while a .vtt beside it drew fine, and nothing
// anywhere said why. A viewer reported it as "this episode has no subtitles".
//
// The archives had been built and published the whole time. The table was the
// only thing missing, which is why this asserts the table rather than the
// renderer: a payload that exists and is not listed is indistinguishable from
// one that was never built.
class NativeArchivesTest {
	@Test
	fun subtitlePayloadsBelongToTheEngine() {
		for (platform in HostPlatform.entries) {
			assertEquals(null, NativeArchives.of(NativeRuntimeKind.LIB_ASS, platform))
		}
	}

	@Test
	fun mediaBackendResolvesToTheAddressTheReleaseMakes() {
		val libmpv = assertNotNull(NativeArchives.of(NativeRuntimeKind.LIB_MPV, HostPlatform.WINDOWS_X64))
		assertEquals(releaseAddress("libmpv.windows-x64.source"), libmpv.url)
	}

	// The lock holds the address the release script publishes to.
	private fun releaseAddress(key: String): String =
		File("tools/native-payloads.lock")
			.readLines()
			.first { line -> line.startsWith("$key=") }
			.substringAfter('=')
}
