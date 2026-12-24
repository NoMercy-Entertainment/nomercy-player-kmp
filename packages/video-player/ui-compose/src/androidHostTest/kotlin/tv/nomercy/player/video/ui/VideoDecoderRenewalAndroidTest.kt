// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.Size
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoDecoderRenewalAndroidTest {
	private val player = TrackPlayer()

	private fun settle() = shadowOf(Looper.getMainLooper()).idle()

	@Test
	fun theDecoderIsReleasedAndMadeAgainOnTheNewSurface() {
		renewVideoDecoder(player)
		settle()

		assertEquals(listOf(true, false), player.videoTrackTurnedOff)
	}

	@Test
	fun theVideoTrackWaitsForTheNewSurface() {
		player.resize(Size.ZERO)

		renewVideoDecoder(player)
		settle()
		val beforeTheSurface = player.videoTrackTurnedOff.toList()
		player.resize(FULL_HD)
		settle()

		assertEquals(listOf(true), beforeTheSurface)
		assertEquals(listOf(true, false), player.videoTrackTurnedOff)
	}

	@Test
	fun aTitleWithoutVideoKeepsItsTracks() {
		player.hasVideo = false

		renewVideoDecoder(player)
		settle()

		assertEquals(emptyList(), player.videoTrackTurnedOff)
	}
}

private val FULL_HD = Size(1920, 1080)

private class TrackPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
	val videoTrackTurnedOff: MutableList<Boolean> = mutableListOf()
	var hasVideo: Boolean = true

	private var parameters: TrackSelectionParameters = TrackSelectionParameters.DEFAULT
	private var surfaceSize: Size = FULL_HD

	private val videoOff: Boolean
		get() = C.TRACK_TYPE_VIDEO in parameters.disabledTrackTypes

	fun resize(size: Size) {
		surfaceSize = size
		invalidateState()
	}

	private fun tracks(): Tracks {
		val video = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build()
		val selected = booleanArrayOf(hasVideo && !videoOff)
		return Tracks(listOf(Tracks.Group(TrackGroup(video), false, intArrayOf(C.FORMAT_HANDLED), selected)))
	}

	override fun getState(): State =
		State
			.Builder()
			.setAvailableCommands(
				Player.Commands
					.Builder()
					.addAllCommands()
					.build(),
			).setPlaybackState(Player.STATE_READY)
			.setTrackSelectionParameters(parameters)
			.setSurfaceSize(surfaceSize)
			.setPlaylist(
				ImmutableList.of(
					MediaItemData
						.Builder("film")
						.setTracks(tracks())
						.build(),
				),
			).build()

	override fun handleSetTrackSelectionParameters(
		trackSelectionParameters: TrackSelectionParameters,
	): ListenableFuture<*> {
		parameters = trackSelectionParameters
		videoTrackTurnedOff += videoOff
		return Futures.immediateVoidFuture()
	}
}
