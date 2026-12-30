// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.plugins.cast.CastSenderEvents
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestCastPickerTest {
	// casting/device-gone
	@Test
	fun openingThePickerWithNoReceiversLeavesThePlayerDisconnected() =
		runTest {
			val room = Room(this)
			val discovery = checkNotNull(room.cast.senderEvents)
			discovery.onAvailability(false)

			room.sender.connect()
			testScheduler.runCurrent()

			assertFalse(room.sender.isConnected())
			assertNull(room.sender.deviceName())
			assertTrue(room.events.none { it is CastSenderEvents.Connected })
			assertTrue(room.cast.loads.isEmpty())
		}
}
