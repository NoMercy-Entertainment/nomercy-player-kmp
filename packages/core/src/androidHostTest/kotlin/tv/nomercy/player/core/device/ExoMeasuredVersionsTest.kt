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
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What failed in ExoPlayer holds for the version of the codec it named, and for no other version. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoMeasuredVersionsTest {
	private val memory = MeasuredMemory("box|14", filesToBelieve = 1)
	private val events =
		ExoSourceEvents(
			host = AndroidDeviceHost(ApplicationProvider.getApplicationContext<Context>()),
			declaredRange = { VideoRange.SDR },
			emit = { _, _ -> },
			scope = CoroutineScope(Dispatchers.Unconfined),
			memory = { memory },
		)

	private val tenBits: ColorInfo =
		ColorInfo
			.Builder()
			.setLumaBitdepth(10)
			.setChromaBitdepth(10)
			.build()

	private val playedPicture: Format =
		Format
			.Builder()
			.setId("1")
			.setContainerMimeType(MimeTypes.VIDEO_MATROSKA)
			.setSampleMimeType(MimeTypes.VIDEO_H265)
			.setCodecs("hvc1.2.4.L120.90")
			.setColorInfo(tenBits)
			.setWidth(1920)
			.setHeight(1080)
			.setFrameRate(24f)
			.build()

	private val offeredPicture =
		VideoFacts(VideoCodec.H265, 1920, 1080, frameRate = 24.0, bitDepth = 10, range = VideoRange.SDR)

	@BeforeTest
	fun installTheDecoders() {
		InstalledDecoders.forget()
		InstalledDecoders.video(
			MimeTypes.VIDEO_H265,
			CodecProfileLevel.HEVCProfileMain10,
			CodecProfileLevel.HEVCHighTierLevel51,
		)
		listOf(MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_X, MimeTypes.AUDIO_E_AC3)
			.forEach { type -> InstalledDecoders.sound(type) }
	}

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	private fun fail(
		reason: ReasonCode,
		picture: Format = playedPicture,
		soundType: String = MimeTypes.AUDIO_E_AC3,
	) {
		val sound: Format =
			Format
				.Builder()
				.setSampleMimeType(soundType)
				.setChannelCount(2)
				.build()
		val groups: List<Tracks.Group> =
			listOf(picture, sound).map { format ->
				Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))
			}
		events.newItem(isPlaylist = false)
		events.tracksChanged(Tracks(groups))
		val isSound: Boolean = reason == ReasonCode.MEASURED_NO_SOUND
		val part: Part = if (isSound) Part.SOUND_DECODER else Part.VIDEO_DECODER
		val verdict = Verdict.Refused(RefusalScope.Codec, ReasonCode.MEASURED_DECODE_ERROR, Proof.Measured(5.0))
		val cause = PlaybackException("test", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
		events.givenUp(SourceRefused("0", part, verdict, atSeconds = 5.0), cause)
	}

	private fun isRemembered(
		picture: VideoFacts? = null,
		sound: SoundFacts? = null,
	): Boolean {
		val url = "https://example.com/film.mkv"
		return memory.find(SourceVersion("v:film", url, SourceContainer.MKV, video = picture), sound).isNotEmpty()
	}

	/** The versions of [codec] in an offer that count as silent after a track of [soundType] gave no sound. */
	private fun silentVersions(
		soundType: String,
		codec: SoundCodec,
	): List<String?> {
		fail(ReasonCode.MEASURED_NO_SOUND, soundType = soundType)
		return listOf(null, "core", "hra", "hd_ma", "x", "joc").filter { version ->
			isRemembered(sound = SoundFacts(codec, channels = 2, version = version))
		}
	}

	@Test
	fun silentDtsHdSaysNothingAboutDtsCore() =
		assertEquals(listOf<String?>("hra", "hd_ma"), silentVersions(MimeTypes.AUDIO_DTS_HD, SoundCodec.DTS))

	@Test
	fun silentDtsXSaysNothingAboutTheOtherVersions() =
		assertEquals(listOf<String?>("x"), silentVersions(MimeTypes.AUDIO_DTS_X, SoundCodec.DTS))

	@Test
	fun silentDtsWithoutAVersionCountsOnlyForDtsWithoutOne() =
		assertEquals(listOf<String?>(null), silentVersions(MimeTypes.AUDIO_DTS, SoundCodec.DTS))

	@Test
	fun silentObjectSoundSaysNothingAboutPlainSurround() =
		assertEquals(listOf<String?>("joc"), silentVersions(MimeTypes.AUDIO_E_AC3_JOC, SoundCodec.EAC3))

	@Test
	fun aPictureWithoutAFrameRateCountsOnlyForAnOfferWithoutOne() {
		val withoutRate: Format = playedPicture.buildUpon().setFrameRate(Format.NO_VALUE.toFloat()).build()
		fail(ReasonCode.MEASURED_BLACK_PICTURE, withoutRate)

		assertEquals(false, isRemembered(offeredPicture))
		assertEquals(true, isRemembered(offeredPicture.copy(frameRate = null)))
	}

	/** The range extensions profile of H.265 holds 4:2:0, 4:2:2 and 4:4:4. */
	@Test
	fun aProfileThatHidesItsColorDetailCountsOnlyForAnOfferThatDoesNotKnowItEither() {
		fail(ReasonCode.MEASURED_BLACK_PICTURE, playedPicture.buildUpon().setCodecs("hvc1.4.10.L120.90").build())

		assertEquals(false, isRemembered(offeredPicture))
		assertEquals(false, isRemembered(offeredPicture.copy(chroma = Chroma.YUV422)))
		assertEquals(true, isRemembered(offeredPicture.copy(chroma = null)))
	}

	@Test
	fun aPictureWithEveryValueIsFoundInAnOffer() {
		fail(ReasonCode.MEASURED_BLACK_PICTURE)

		assertEquals(true, isRemembered(offeredPicture))
		assertEquals(false, isRemembered(offeredPicture.copy(isInterlaced = true)))
	}
}
