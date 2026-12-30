// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.AudioTrackDescriptor
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.video.cast.RemoteDevice
import tv.nomercy.player.video.cast.receiver.CastSignIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackageImportsTest {
	@Test
	fun missingTrackDetailsStayUnknown() {
		val track: AudioTrackDescriptor = AudioTrack("commentary")
		assertNull(track.channels)
		assertNull(track.language)
		assertNull(track.label)
	}

	@Test
	fun signInAcceptsTheSharedCredentialContract() =
		runTest {
			val handler: tv.nomercy.player.core.plugins.cast.CastSignIn =
				CastSignIn { credentials, load -> credentials.credentialsType == "session" && load == null }
			assertTrue(handler.signIn(CastCredentials("example", "session"), null))
		}

	@Test
	fun discoveryRemovesOnlyTheServiceSuffix() {
		val device: tv.nomercy.player.core.plugins.cast.RemoteDevice =
			RemoteDevice("room", "Room-12345", "example.com", 7626)
		assertEquals("Room", device.displayName)
	}
}
