// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.InMemoryStorage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** ExoPlayer plays an item of the shared case file; what fails is found for that item in an offer. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoMeasuredSourcesTest {
	private val offered: SourceVersion =
		checkNotNull(handshakeResource("cases.json")["offers"])
			.jsonObject
			.getValue("hdr_only")
			.let { offer -> offerFrom(offer.jsonObject) }
			.versions
			.single()

	private val memory = MeasuredMemory("box|14", InMemoryStorage(), filesToBelieve = 1)
	private val refused: MutableList<SourceRefused> = mutableListOf()
	private val chosen: MutableList<SourceChosen> = mutableListOf()

	private val events =
		ExoSourceEvents(
			host = AndroidDeviceHost(ApplicationProvider.getApplicationContext<Context>()),
			declaredRange = { VideoRange.HDR10 },
			emit = { _, payload ->
				if (payload is SourceRefused) refused += payload
				if (payload is SourceChosen) chosen += payload
			},
			scope = CoroutineScope(Dispatchers.Unconfined),
			memory = { memory },
		)

	/** The item as its playlist lists it. Media3 names the playlist as its container. */
	private val listed: Format =
		Format
			.Builder()
			.setId("0")
			.setContainerMimeType(MimeTypes.APPLICATION_M3U8)
			.setSampleMimeType(MimeTypes.VIDEO_H265)
			.setCodecs(offered.video?.codecTag)
			.setWidth(3840)
			.setHeight(2160)
			.setFrameRate(23.976f)
			.setPeakBitrate(25_000_000)
			.build()

	/** The same picture as it comes out of a loaded piece. */
	private val shown: Format = listed.buildUpon().setContainerMimeType(MimeTypes.VIDEO_MP4).build()

	private val sound: Format =
		Format
			.Builder()
			.setId("sound")
			.setSampleMimeType(MimeTypes.AUDIO_AAC)
			.setChannelCount(2)
			.setSampleRate(48_000)
			.build()

	@BeforeTest
	fun openThePlaylist() {
		InstalledDecoders.forget()
		InstalledDecoders.video(
			MimeTypes.VIDEO_H265,
			CodecProfileLevel.HEVCProfileMain10,
			CodecProfileLevel.HEVCHighTierLevel51,
			largest = 4096 to 2176,
		)
		InstalledDecoders.sound(MimeTypes.AUDIO_AAC, CodecProfileLevel.AACObjectLC)
		open()
	}

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	private fun open() {
		events.newItem(isPlaylist = true)
		events.tracksChanged(Tracks(listOf(listed, sound).map(::playing)))
	}

	private fun playing(format: Format) =
		Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))

	private fun stopWith(format: Format) {
		val cause = IllegalStateException("test")
		val code: Int = PlaybackException.ERROR_CODE_DECODING_FAILED
		val error = ExoPlaybackException.createForRenderer(cause, "test", 0, format, C.FORMAT_HANDLED, false, code)
		events.refusalAfter(error, shown, atSeconds = 312.0)?.let(events::refuse)
	}

	private fun remembered(): List<ReasonCode> = memory.find(offered).map(MeasuredFailure::reason)

	private fun told(): List<Triple<Part, ReasonCode, Double?>> =
		refused.map { Triple(it.part, it.verdict.reason, it.atSeconds) }

	@Test
	fun aBlackPictureIsToldOneTimeAndFoundForTheSameItemOfAnOffer() {
		repeat(3) { second -> events.measured(ReasonCode.MEASURED_BLACK_PICTURE, shown, atSeconds = 5.0 + second) }

		assertEquals(listOf(Triple(Part.VIDEO_DECODER, ReasonCode.MEASURED_BLACK_PICTURE, 5.0)), told())
		assertEquals(listOf(ReasonCode.MEASURED_BLACK_PICTURE), remembered())
	}

	@Test
	fun stutterIsRememberedAndNotTold() {
		events.measured(ReasonCode.MEASURED_DROPPED_FRAMES, shown, atSeconds = 10.0)

		assertEquals(emptyList(), told())
		assertEquals(listOf(ReasonCode.MEASURED_DROPPED_FRAMES), remembered())
	}

	@Test
	fun silenceBlamesTheSoundAndStaysBesideTheStutter() {
		events.measured(ReasonCode.MEASURED_NO_SOUND, shown, atSeconds = 5.0)
		events.measured(ReasonCode.MEASURED_DROPPED_FRAMES, shown, atSeconds = 10.0)

		assertEquals(listOf(Triple(Part.SOUND_OUTPUT, ReasonCode.MEASURED_NO_SOUND, 5.0)), told())
		assertEquals(listOf(ReasonCode.MEASURED_DROPPED_FRAMES, ReasonCode.MEASURED_NO_SOUND), remembered())
	}

	@Test
	fun aSoundDecoderThatStoppedIsRememberedForTheSound() {
		events.measured(ReasonCode.MEASURED_DROPPED_FRAMES, shown, atSeconds = 10.0)
		stopWith(sound)

		assertEquals(listOf(Triple(Part.SOUND_DECODER, ReasonCode.MEASURED_DECODE_ERROR, 312.0)), told())
		assertEquals(listOf(false, true), memory.find(offered).map(MeasuredFailure::isSoundDecoder))
	}

	@Test
	fun anOldAnswerIsKnownWhenTheItemOpensAgainAndNeverExplainsANewFailure() {
		runBlocking { memory.add(offered, MeasuredFailure(offered.id, ReasonCode.MEASURED_BLACK_PICTURE, 5.0)) }
		open()
		events.firstPicture(ShownPicture(shown, atSeconds = 0.0, isPicked = false))
		assertEquals(ReasonCode.MEASURED_BLACK_PICTURE, chosen.single().verdicts[Part.VIDEO_DECODER]?.reason)

		stopWith(shown)
		assertEquals(listOf(Triple(Part.VIDEO_DECODER, ReasonCode.MEASURED_DECODE_ERROR, 312.0)), told())
	}
}
