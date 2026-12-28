// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.desktopDeviceHost
import kotlin.test.Test
import kotlin.test.assertSame

class EngineDeviceHostTest {
	@Test
	fun bothEnginesTellTheOneHostOfThisComputer() {
		val video = MpvVideoBackend(FakeLibMpv().library)
		val audio = MpvAudioBackend { MpvVideoBackend(FakeLibMpv().library) }

		assertSame(desktopDeviceHost, video.deviceHost)
		assertSame(desktopDeviceHost, audio.deviceHost)

		video.release()
		audio.release()
	}
}
