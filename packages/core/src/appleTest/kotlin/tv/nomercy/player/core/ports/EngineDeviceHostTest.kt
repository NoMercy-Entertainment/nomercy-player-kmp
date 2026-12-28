// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test
import kotlin.test.assertSame

class EngineDeviceHostTest {
	@Test
	fun bothEnginesTellTheOneHostOfThisDevice() {
		val video = AVPlayerVideoBackend()
		val audio = AVPlayerAudioBackend()

		assertSame(appleDeviceHost, video.deviceHost)
		assertSame(appleDeviceHost, audio.deviceHost)

		video.release()
		audio.release()
	}
}
