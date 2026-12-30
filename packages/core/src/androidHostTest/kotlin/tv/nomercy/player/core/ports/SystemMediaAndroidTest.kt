// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.Player
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemMediaAndroidTest {
	private val song = NowPlaying(title = "Rain", artist = "Glass Trio", album = "Seasons", durationMs = 90_000)

	@Test
	fun aTitleUpdateKeepsTheSpeedAndPositionChosenAfterBuffering() {
		var elapsed = 0L
		val bridge = TransportSimpleBasePlayer(updateWindowMs = 0, nowMs = { elapsed })
		bridge.setNowPlaying(song)
		bridge.setPlayback(TransportPlaybackState.PLAYING, 24_000, 0.0)
		bridge.setPlayback(TransportPlaybackState.PLAYING, 24_000, 1.5)
		elapsed = 2_000
		bridge.setNowPlaying(song.copy(title = "Summer Rain"))
		assertEquals(1.5f, bridge.playbackParameters.speed)
		assertEquals(27_000L, bridge.currentPosition)
	}

	// line-start/android-metadata-resets
	@Test
	fun correctingTheTitlePreservesTheRunningClockAndPlayState() {
		val bridge = TransportSimpleBasePlayer(updateWindowMs = 0)
		bridge.setNowPlaying(song)
		bridge.setPlayback(TransportPlaybackState.PLAYING, 24_000)
		val position = bridge.currentPosition
		assertTrue(position >= 24_000)

		bridge.setNowPlaying(song.copy(title = "Summer Rain"))

		assertEquals("Summer Rain", bridge.mediaMetadata.title?.toString())
		assertTrue(bridge.playWhenReady)
		assertEquals(Player.STATE_READY, bridge.playbackState)
		assertEquals(position, bridge.currentPosition)
	}

	// system-setup/car-queue-has-title
	@Test
	fun theOnlyCarQueueItemCarriesTheSongArtistAndAlbum() {
		val bridge = TransportSimpleBasePlayer(updateWindowMs = 0)
		bridge.setNowPlaying(song)
		bridge.setPlayback(TransportPlaybackState.PLAYING, 0)

		assertEquals(1, bridge.mediaItemCount)
		val row = bridge.getMediaItemAt(0).mediaMetadata
		assertEquals(song.title, row.title?.toString())
		assertEquals(song.artist, row.artist?.toString())
		assertEquals(song.album, row.albumTitle?.toString())
	}
}
