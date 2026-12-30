// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugins.cast.WakeOutcome
import kotlin.test.Test
import kotlin.test.assertEquals

class DiscoveryImportsTest {
	@Test
	fun theDesktopStillDeclinesWakeRequests() =
		runTest {
			val waker: CastWaker = defaultCastWaker()
			assertEquals(WakeOutcome.UNSUPPORTED, waker.wake("room"))
		}

	@Test
	fun desktopDiscoveryStartsWithAnEmptyDeviceList() {
		val discovery: DeviceDiscovery = defaultDeviceDiscovery()
		discovery.start()
		try {
			assertEquals(emptyList(), discovery.devices.value)
		} finally {
			discovery.stop()
		}
	}
}
