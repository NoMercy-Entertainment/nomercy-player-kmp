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
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
internal class KnownForcedCaptionsAndroidTest {
	private val meter = DefaultBandwidthMeter.Builder(ApplicationProvider.getApplicationContext()).build()
	private val selector = trackSelector(meter)
	private val renderers = arrayOf(renderer(C.TRACK_TYPE_AUDIO), renderer(C.TRACK_TYPE_TEXT))

	@BeforeTest
	fun start() {
		selector.init({}, meter)
	}

	@AfterTest
	fun release() = selector.release()

	private fun renderer(type: Int): RendererCapabilities =
		object : RendererCapabilities by EveryVideo {
			override fun getName(): String = "renderer-$type"

			override fun getTrackType(): Int = type

			override fun supportsFormat(format: Format): Int =
				if (MimeTypes.getTrackType(format.sampleMimeType) == type) {
					EveryVideo.supportsFormat(format)
				} else {
					RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
				}
		}

	private fun group(
		language: String,
		format: String,
		flags: Int = if (format == MimeTypes.TEXT_VTT) C.SELECTION_FLAG_FORCED else 0,
	): TrackGroup {
		val track =
			Format
				.Builder()
				.setLanguage(language)
				.setSampleMimeType(format)
				.setSelectionFlags(flags)
		return TrackGroup("$format-$language-$flags", track.build())
	}

	private fun select(
		language: String,
		groups: TrackGroupArray,
	): Tracks {
		selector.parameters = selector.buildUponParameters().setPreferredAudioLanguage(language).build()
		return selector.selectTracks(renderers, groups, MediaPeriodId("film"), Timeline.EMPTY).tracks
	}

	// tracks/forced-default
	@Test
	fun aForcedTrackListedFirstDoesNotDisplaceTheRegularPlaylistDefault() {
		val groups =
			TrackGroupArray(
				group("en", MimeTypes.AUDIO_AAC),
				group("en", MimeTypes.TEXT_VTT),
				group("en", MimeTypes.TEXT_VTT, C.SELECTION_FLAG_DEFAULT),
			)
		val tracks = select("en", groups)
		assertEquals(listOf(true, false), ExoTrackMapper.subtitleTracks(tracks).map { it.forced })
		assertEquals(false, ExoTrackMapper.selectedSubtitleTrack(tracks)?.forced)
	}

	// tracks/forced-language
	@Test
	fun automaticForcedCaptionsFollowTheChosenSoundtrack() {
		val groups =
			TrackGroupArray(
				group("en", MimeTypes.AUDIO_AAC),
				group("nl", MimeTypes.AUDIO_AAC),
				group("nl", MimeTypes.TEXT_VTT),
				group("en", MimeTypes.TEXT_VTT),
			)
		for (language in listOf("en", "nl")) {
			val tracks = select(language, groups)
			assertEquals(language, ExoTrackMapper.selectedAudioTrack(tracks)?.language)
			val caption = ExoTrackMapper.selectedSubtitleTrack(tracks)
			assertEquals(language, caption?.language)
			assertEquals(true, caption?.forced)
		}
	}
}
