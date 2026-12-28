// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.MediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A player built as an app builds it: the engine alone knows which sound plays. */
class PlayingAudioTrackTest {
	private val flac = AudioTrack("1", "und", "Audio", channels = 2, codec = "flac")

	private class TrackEngine(
		var playing: AudioTrack? = null,
		val engine: SilentBackend = SilentBackend(),
	) : MediaBackend by engine {
		override fun audioTrack(): AudioTrack? = playing
	}

	@Test
	fun theMusicPlayerAnswersTheTrackItsEnginePlays() =
		runTest {
			val backend = TrackEngine()
			val announced: MutableList<Double?> = mutableListOf()
			val player = NMMusicPlayer(backend, scope = backgroundScope)
			player.on(CoreEvents.AudioTrack) { announced += it.id }
			player.setup()
			player.ready().await()
			assertNull(player.audioTrack())

			backend.playing = flac
			backend.engine.fire("audioselectionapplied", null)
			runCurrent()

			assertEquals(flac, player.audioTrack())
			assertEquals(listOf(flac), player.audioTracks())
			assertEquals(listOf<Double?>(0.0), announced)
		}
}
