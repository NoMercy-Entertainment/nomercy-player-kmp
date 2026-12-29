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
import android.media.MediaCodecInfo.VideoCapabilities
import android.util.Range
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A phone with four picture decoders and three sound decoders. */
@OptIn(UnstableApi::class)
private fun installThePhone() {
	InstalledDecoders.forget()
	InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
	InstalledDecoders.video(
		MimeTypes.VIDEO_H265,
		CodecProfileLevel.HEVCProfileMain10,
		CodecProfileLevel.HEVCMainTierLevel51,
		largest = 3840 to 2160,
	)
	InstalledDecoders.video(
		MimeTypes.VIDEO_AV1,
		CodecProfileLevel.AV1ProfileMain8,
		CodecProfileLevel.AV1Level51,
		isChip = false,
	)
	InstalledDecoders.sound(MimeTypes.AUDIO_AAC, CodecProfileLevel.AACObjectLC)
	InstalledDecoders.sound(MimeTypes.AUDIO_MPEG)
	InstalledDecoders.sound(MimeTypes.AUDIO_DTS)
}

private fun phone(): DeviceHost =
	AndroidDeviceHost(ApplicationProvider.getApplicationContext(), newSink = { SurroundReceiver() })

/** Every reason Android can give comes out of the real host, asked about a real kind of file. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [MixingAudio::class])
internal class AndroidReasonsTest(
	private val case: ReasonCase,
) {
	@BeforeTest
	fun prepareTheDevice() {
		installThePhone()
		case.prepare(ApplicationProvider.getApplicationContext<Context>())
	}

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	@Test
	fun androidGivesThisReason() {
		val verdicts: Map<Part, Verdict> = case.judgeOf(phone()).judge(case.source)
		assertEquals(case.reason, verdicts[case.part]?.reason)
	}

	companion object {
		@JvmStatic
		@Parameters(name = "{0}")
		fun cases(): List<ReasonCase> = REASON_CASES
	}
}

/** A chip that opens every size it lists and reaches 10 frames per second. */
@Implements(VideoCapabilities::class)
class SlowPictures {
	@Implementation
	fun getAchievableFrameRatesFor(
		width: Int,
		height: Int,
	): Range<Double> {
		require(width > 0 && height > 0)
		return Range(5.0, 10.0)
	}
}

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidOwnDeviceReasonsTest {
	@BeforeTest
	fun installTheDecoders() = installThePhone()

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	@Test
	@Config(shadows = [SlowPictures::class])
	fun aChipMeasuredSlowerThanTheFilmIsRough() {
		val film = VideoFacts(VideoCodec.H264, 1920, 1080, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR)
		val verdict: Verdict = VideoDecoderJudge(AndroidVideoDecoders(), needsDecoderChip = true).judge(film)
		assertEquals(ReasonCode.SYSTEM_SAYS_ROUGH, verdict.reason)
	}

	@Test
	@Config(shadows = [UsbConverterAudio::class, StereoOutput::class])
	fun aUsbConverterPlaysTheRateOfTheFileUnchangedWhenTheViewerWantsThat() {
		val song = SoundFacts(SoundCodec.AAC, channels = 2, sampleRateHz = 96_000)
		val source = SourceVersion("song", "https://example.com/song", SourceContainer.M4A, sound = listOf(song))
		val verdicts = SourceJudge(phone(), PlaybackWishes(isBitPerfect = true)).judge(source)
		assertEquals(ReasonCode.OUTPUT_BIT_PERFECT, verdicts[Part.SOUND_OUTPUT]?.reason)
	}
}

class ReasonCountTest {
	@Test
	fun everyReasonHasATestOrAWhyNot() {
		val tested: List<ReasonCode> = REASON_CASES.map(ReasonCase::reason) + REASONS_WITH_THEIR_OWN_DEVICE
		val counted: List<ReasonCode> = tested + REASONS_ANDROID_NEVER_GIVES.keys + FAULTS

		assertEquals(emptySet(), ReasonCode.entries.toSet() - counted.toSet())
		assertEquals(ReasonCode.entries.size, counted.size)
	}
}
