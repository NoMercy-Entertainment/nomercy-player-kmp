// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.device.ExoVariants
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.VideoRange
import tv.nomercy.player.core.events.LevelSwitchedPayload
import tv.nomercy.player.core.events.StreamLevelSwitchedPayload
import kotlin.test.Test
import kotlin.test.assertEquals

/** The quality list of a whole Tracks snapshot, which needs the framework to build one. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoQualityListTest {
	private fun rung(
		bitrate: Int,
		roleFlags: Int = 0,
	): Format =
		Format
			.Builder()
			.setSampleMimeType(MimeTypes.VIDEO_H264)
			.setWidth(1920)
			.setHeight(1080)
			.setPeakBitrate(bitrate)
			.setRoleFlags(roleFlags)
			.build()

	@Test
	fun theDecoderReportsOnlyChangesInTheVisibleList() {
		val first = rung(4_000_000)
		val hidden = rung(6_000_000)
		val last = rung(8_000_000)
		val group = TrackGroup(first, hidden, last)
		val support = intArrayOf(C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_HANDLED)
		val tracks = Tracks(listOf(Tracks.Group(group, true, support, booleanArrayOf(true, false, true))))
		val bus = StringEventBus()
		val levels = PlayingLevel(bus)
		val heard = mutableListOf<Any?>()
		bus.on(CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED) { heard += it }
		bus.on(CanonicalBackendEvent.LEVEL_SWITCHED) { heard += it }

		for (format in listOf(first, hidden, last, last, first)) {
			levels.inputFormat(tracks, format)
		}

		assertEquals(
			listOf<Any?>(
				LevelSwitchedPayload(0.0),
				StreamLevelSwitchedPayload(0.0, "1080p"),
				LevelSwitchedPayload(1.0),
				StreamLevelSwitchedPayload(1.0, "1080p"),
				LevelSwitchedPayload(0.0),
				StreamLevelSwitchedPayload(0.0, "1080p"),
			),
			heard,
		)
	}

	@Test
	fun aKeyFrameOnlyTrackIsNoQuality() {
		val group = TrackGroup(rung(bitrate = 6_000_000), rung(bitrate = 400_000, roleFlags = C.ROLE_FLAG_TRICK_PLAY))
		val support = intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED)
		val tracks = Tracks(listOf(Tracks.Group(group, false, support, booleanArrayOf(true, false))))

		assertEquals(listOf(6_000_000), ExoTrackMapper.qualityLevels(tracks).map { level -> level.bitrate })
	}

	@Test
	fun aRungTheDeviceCannotPlayIsMarkedWithWhy() {
		val group = TrackGroup(rung(bitrate = 6_000_000), rung(bitrate = 8_000_000), rung(bitrate = 9_000_000))
		val support = intArrayOf(C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_EXCEEDS_CAPABILITIES)
		val tracks = Tracks(listOf(Tracks.Group(group, false, support, booleanArrayOf(true, false, false))))

		val levels = ExoTrackMapper.qualityLevels(tracks)

		assertEquals(listOf(true, false, false), levels.map { level -> level.supported })
		assertEquals(
			listOf(null, ReasonCode.VIDEO_CODEC_MISSING, ReasonCode.VIDEO_PROPERTY_UNSUPPORTED),
			levels.map { level -> level.refusal },
		)
	}

	@Test
	fun aKeyFrameOnlyTrackIsNoVariant() {
		val group = TrackGroup(rung(bitrate = 6_000_000), rung(bitrate = 400_000, roleFlags = C.ROLE_FLAG_TRICK_PLAY))
		val support = intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED)
		val tracks = Tracks(listOf(Tracks.Group(group, false, support, booleanArrayOf(true, false))))
		val variants = ExoVariants(declaredRange = { VideoRange.SDR }, offered = { null })

		variants.tracksChanged(tracks)

		assertEquals(listOf(6_000_000), variants.listed.map { variant -> variant.format.peakBitrate })
	}
}
