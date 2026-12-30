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
	fun onlyAnAudioCodecWithNoPlayableAlternativeFailsTheTitle() {
		val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).build()
		val audio = TrackGroup(format)
		val missing = Tracks.Group(audio, false, intArrayOf(C.FORMAT_UNSUPPORTED_SUBTYPE), booleanArrayOf(false))
		val playable = Tracks.Group(audio, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))
		val video = Tracks.Group(TrackGroup(rung(1_000_000)), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))

		assertEquals(missing, unsupportedTrack(Tracks(listOf(video, missing))))
		assertEquals(null, unsupportedTrack(Tracks(listOf(video, missing, playable))))
		assertEquals(null, unsupportedTrack(Tracks(listOf(video))))
	}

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
	fun hlsReportsThePlayingLevelWhenVideoBitratesDifferFromPlaylistPeaks() {
		val low = hlsChoice("0", 640, 360, 577_360)
		val middle = hlsChoice("1", 960, 540, 1_202_358)
		val high = hlsChoice("2", 1280, 720, 2_385_363)
		val tracks = adaptiveTracks(TrackGroup(low, middle, high))
		val top = high.decoderInput(2_200_000)
		val heard = playingLevels(tracks, top, low.decoderInput(450_000), middle.decoderInput(1_050_000), top, top)

		assertEquals(listOf(2.0, 0.0, 1.0, 2.0).map(::LevelSwitchedPayload), heard)
	}

	@Test
	fun aSharedIdNeedsAnUnambiguousBitrate() {
		val first = hlsChoice("shared", 1920, 1080, 4_000_000)
		val second = first.buildUpon().setPeakBitrate(8_000_000).build()
		val tracks = adaptiveTracks(TrackGroup(first, second))
		val heard = playingLevels(tracks, first.decoderInput(3_000_000), second.decoderInput(8_000_000))

		assertEquals(listOf(LevelSwitchedPayload(1.0)), heard)
	}

	private fun playingLevels(
		tracks: Tracks,
		vararg inputs: Format,
	): List<Any?> {
		val bus = StringEventBus()
		val levels = PlayingLevel(bus)
		val heard = mutableListOf<Any?>()
		bus.on(CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED) { heard += it }
		for (input in inputs) levels.inputFormat(tracks, input)
		return heard
	}

	private fun adaptiveTracks(group: TrackGroup): Tracks {
		val support = IntArray(group.length) { C.FORMAT_HANDLED }
		return Tracks(listOf(Tracks.Group(group, true, support, BooleanArray(group.length) { true })))
	}

	private fun hlsChoice(
		id: String,
		width: Int,
		height: Int,
		peak: Int,
	): Format =
		rung(peak)
			.buildUpon()
			.setId(id)
			.setCodecs(if (height == 360) "avc1.4d401e" else "avc1.4d401f")
			.setContainerMimeType(MimeTypes.APPLICATION_M3U8)
			.setWidth(width)
			.setHeight(height)
			.build()

	private fun Format.decoderInput(bitrate: Int): Format =
		buildUpon()
			.setId(null)
			.setCodecs(codecs?.replace('d', 'D'))
			.setContainerMimeType(MimeTypes.VIDEO_MP4)
			.setAverageBitrate(bitrate)
			.setPeakBitrate(bitrate)
			.build()
			.withManifestFormatInfo(buildUpon().setSampleMimeType(null).build())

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
