// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.plugin.fakes.RecordingTransportCommands
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

class SystemMediaTest {
	private class Clip(
		override val id: String,
	) : PlaylistItem {
		override val title = id
		override val url = "https://example.com/$id.mp4"
	}

	private val opened = mutableListOf<FakeSystemTransport>()
	private val session =
		MediaSessionPlugin(
			commands = RecordingTransportCommands(),
			openTransport = { FakeSystemTransport().also { opened += it } },
		)

	private suspend fun playing(): ComposedPlayer {
		val player = ComposedPlayer(backend = null)
		player.setup()
		player.addPlugin(session)
		player.emit(CoreEvents.Item, ItemChange(item = Clip("Dawn"), index = 0))
		player.emit(CoreEvents.Play, PlaySource())
		return player
	}

	// system-setup/handback-keeps-session
	@Test
	fun handbackRestoresLocalTitleAndPlaybackWithoutAnotherEngineEvent() =
		runTest {
			val player = playing()
			val original = opened.single()
			assertEquals(TransportPlaybackState.PLAYING, original.lastState)
			original.release()

			session.republish()

			assertEquals(2, opened.size)
			assertEquals("Dawn", opened.last().lastNowPlaying?.title)
			assertEquals(TransportPlaybackState.PLAYING, opened.last().lastState)
			assertFalse(opened.last().released)
			player.dispose()
		}

	// system-setup/null-item-keeps-session
	@Test
	fun replacingTheQueueKeepsTheSameSessionThroughTheEmptyItem() =
		runTest {
			val player = playing()
			val transport = opened.single()
			player.emit(CoreEvents.Item, ItemChange(item = null, index = 0))

			assertFalse(transport.cleared)
			assertFalse(transport.released)
			player.emit(CoreEvents.Item, ItemChange(item = Clip("Dusk"), index = 0))
			assertSame(transport, opened.single())
			assertEquals("Dusk", transport.lastNowPlaying?.title)
			player.dispose()
		}
}
