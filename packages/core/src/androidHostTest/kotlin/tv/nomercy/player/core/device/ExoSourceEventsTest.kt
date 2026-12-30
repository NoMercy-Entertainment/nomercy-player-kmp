// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.MediaCodecInfo.CodecProfileLevel
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.testing.FakeMediaBackend
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val FAST = 40_000_000L
private const val SLOW = 4_000_000L

/** What an app hears from the player while ExoPlayer plays a playlist with three variants. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoSourceEventsTest {
	private val refused: MutableList<SourceRefused> = mutableListOf()
	private val chosen: MutableList<SourceChosen> = mutableListOf()
	private val switched: MutableList<SourceSwitched> = mutableListOf()

	private val small: Format = variant("0", "avc1.64001f", 720, 3_000_000)
	private val large: Format = variant("1", "avc1.640028", 1080, 8_000_000)
	private val av1: Format = variant("2", "av01.0.08M.08", 1080, 5_000_000)

	private val events: ExoSourceEvents =
		FakeMediaBackend().let { backend ->
			val player = ComposedPlayer(backend = backend)
			player.on(SourceEvents.Refused) { refused += it }
			player.on(SourceEvents.Chosen) { chosen += it }
			player.on(SourceEvents.Switched) { switched += it }
			ExoSourceEvents(
				host = AndroidDeviceHost(ApplicationProvider.getApplicationContext()),
				declaredRange = { VideoRange.SDR },
				emit = backend::fire,
				scope = CoroutineScope(Dispatchers.Unconfined),
			)
		}

	@BeforeTest
	fun openThePlaylist() {
		InstalledDecoders.forget()
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
		open()
	}

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	private fun variant(
		id: String,
		codecs: String,
		height: Int,
		bitrate: Int,
	): Format =
		Format
			.Builder()
			.setId(id)
			.setCodecs(codecs)
			.setSampleMimeType(MimeTypes.getMediaMimeType(codecs))
			.setWidth(height * 16 / 9)
			.setHeight(height)
			.setPeakBitrate(bitrate)
			.build()

	private fun open() {
		events.newItem(isPlaylist = true)
		val support: IntArray = intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED, C.FORMAT_UNSUPPORTED_SUBTYPE)
		val group = Tracks.Group(TrackGroup(small, large, av1), true, support, booleanArrayOf(true, true, false))
		val tracks = Tracks(listOf(group))
		events.tracksChanged(tracks)
		events.tracksChanged(tracks)
	}

	private fun start(
		format: Format,
		bandwidth: Long,
	) {
		events.bandwidthMeasured(bandwidth)
		events.loadStarted(format)
		events.firstPicture(ShownPicture(format, atSeconds = 12.0, isPicked = false))
	}

	private fun switchTo(
		format: Format,
		isPicked: Boolean = false,
	) {
		events.loadStarted(format)
		events.formatChanged(ShownPicture(format, atSeconds = 20.0, isPicked = isPicked))
	}

	@Test
	fun aRefusedVariantIsNamedOneTimeWithItsPartAndReason() {
		assertEquals(
			listOf(Triple("2", Part.VIDEO_DECODER, ReasonCode.VIDEO_CODEC_MISSING)),
			refused.map { Triple(it.id, it.part, it.verdict.reason) },
		)
	}

	private fun failWith(
		code: Int,
		format: Format,
	): SourceRefused? {
		val cause = IllegalStateException("test")
		val error = ExoPlaybackException.createForRenderer(cause, "video", 0, format, C.FORMAT_HANDLED, false, code)
		return events.refusalAfter(error, shown = small, atSeconds = 312.0)
	}

	@Test
	fun aDecoderThatStopsIsNamedWithTheVariantItPlayedAndToldOneTime() {
		refused.clear()
		val refusal: SourceRefused = checkNotNull(failWith(PlaybackException.ERROR_CODE_DECODING_FAILED, large))
		events.refuse(refusal)
		events.refuse(refusal)

		assertEquals(listOf("1" to 312.0), refused.map { it.id to it.atSeconds })
		assertEquals(ReasonCode.MEASURED_DECODE_ERROR, refused.single().verdict.reason)
	}

	@Test
	fun aVariantThatThisDeviceCannotPlayFailsForThatReason() {
		val refusal: SourceRefused? = failWith(PlaybackException.ERROR_CODE_DECODING_FAILED, av1)

		assertEquals(ReasonCode.VIDEO_CODEC_MISSING, refusal?.verdict?.reason)
	}

	@Test
	fun aRequestThatFailsBlamesNoVariant() {
		val lost = ExoPlaybackException.createForSource(IOException("test"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

		assertEquals(null, events.refusalAfter(lost, shown = av1, atSeconds = 312.0))
	}

	// events-and-options/reset-stats
	@Test
	fun theFirstPictureOfANewItemHasNoDownloadEstimateFromTheLastOne() {
		start(large, FAST)
		assertEquals("1" to 12.0, chosen.single().let { it.id to it.atSeconds })
		assertEquals(ReasonCode.LINE_FITS, chosen.single().verdicts[Part.LINE]?.reason)

		open()
		events.loadStarted(large)
		events.firstPicture(ShownPicture(large, atSeconds = 0.0, isPicked = false))
		assertEquals(listOf("1", "1"), chosen.map { it.id })
		assertEquals(ReasonCode.LINE_NOT_MEASURED, chosen.last().verdicts[Part.LINE]?.reason)
		assertEquals(emptyList(), switched)
	}

	@Test
	fun aSlowLineIsTheReasonAsItWasWhenTheSmallerVariantStartedToLoad() {
		start(large, FAST)
		events.bandwidthMeasured(SLOW)
		events.loadStarted(small)
		events.bandwidthMeasured(FAST)
		events.formatChanged(ShownPicture(small, atSeconds = 20.0, isPicked = false))

		assertEquals(listOf("1" to "0"), switched.map { it.from to it.to })
		assertEquals(ReasonCode.LINE_TOO_SLOW, switched.single().because.reason)
	}

	@Test
	fun aFastLineIsTheReasonForALargerVariant() {
		start(small, SLOW)
		events.bandwidthMeasured(FAST)
		switchTo(large)

		assertEquals(listOf(ReasonCode.LINE_FITS), switched.map { it.because.reason })
	}

	@Test
	fun aPickOfTheViewerSendsNoSwitchAndAChangeAfterAFailedLoadBlamesNoPart() {
		start(small, FAST)
		switchTo(large, isPicked = true)
		assertEquals(listOf("0"), chosen.map { it.id })
		assertEquals(emptyList(), switched)

		events.bandwidthMeasured(SLOW)
		events.hasFailedLoad = true
		switchTo(small)
		assertEquals(listOf(ReasonCode.UNEXPLAINED_ERROR), switched.map { it.because.reason })
	}
}
