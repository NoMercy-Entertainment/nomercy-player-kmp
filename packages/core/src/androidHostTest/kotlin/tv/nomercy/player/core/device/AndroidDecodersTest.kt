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
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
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
class AndroidDecodersTest {
	@BeforeTest
	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	private fun judge(video: VideoFacts): Verdict =
		VideoDecoderJudge(AndroidVideoDecoders(), needsDecoderChip = true).judge(video)

	private fun refusedProperty(verdict: Verdict): RefusalScope.Property? =
		(verdict as? Verdict.Refused)?.scope as? RefusalScope.Property

	private val film =
		VideoFacts(VideoCodec.H264, 1920, 1080, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR)

	@Test
	fun aSizeAndARateThatOnlyFailTogetherNameTheCombination() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)

		assertEquals(ReasonCode.SYSTEM_SAYS_SMOOTH, judge(film).reason)
		assertEquals(
			ReasonCode.SYSTEM_SAYS_SMOOTH,
			judge(film.copy(width = 1280, height = 720, frameRate = 60.0)).reason,
		)
		assertEquals(ReasonCode.VIDEO_COMBINATION_UNSUPPORTED, judge(film.copy(frameRate = 60.0)).reason)
	}

	@Test
	fun aPictureWiderThanTheDecoderTakesNamesTheSize() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)

		val verdict: Verdict = judge(film.copy(width = 3840, height = 2160))
		assertEquals(ReasonCode.VIDEO_SIZE_UNSUPPORTED, verdict.reason)
		assertEquals(
			RefusalScope.Property(PropertyName.SIZE, FactValue.Number(3840.0), FactValue.Number(1920.0)),
			refusedProperty(verdict),
		)
	}

	@Test
	fun aMainDecoderNamesTheBitDepthOfAMain10FileAndNotItsProfile() {
		val deep = film.copy(codec = VideoCodec.H265, bitDepth = 10, profile = "Main 10")
		InstalledDecoders.video(MimeTypes.VIDEO_H265, CodecProfileLevel.HEVCProfileMain, CodecProfileLevel.HEVCMainTierLevel51)

		val verdict: Verdict = judge(deep)
		assertEquals(ReasonCode.VIDEO_BIT_DEPTH_UNSUPPORTED, verdict.reason)
		assertEquals(
			RefusalScope.Property(PropertyName.BIT_DEPTH, FactValue.Number(10.0), FactValue.Number(8.0)),
			refusedProperty(verdict),
		)

		// The platform reads its list of decoders once.
		forgetTheDecoders()
		InstalledDecoders.video(MimeTypes.VIDEO_H265, CodecProfileLevel.HEVCProfileMain10, CodecProfileLevel.HEVCMainTierLevel51)
		assertEquals(ReasonCode.SYSTEM_SAYS_SMOOTH, judge(deep).reason)
	}

	@Test
	fun aProfileOrLevelIsTheReasonOnlyWhenNoValueExplainsIt() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileMain, CodecProfileLevel.AVCLevel41)

		assertEquals(ReasonCode.SYSTEM_SAYS_SMOOTH, judge(film.copy(profile = "Main", level = "4.1")).reason)
		assertEquals(ReasonCode.VIDEO_PROFILE_UNSUPPORTED, judge(film.copy(profile = "High")).reason)
		assertEquals(ReasonCode.VIDEO_LEVEL_UNSUPPORTED, judge(film.copy(profile = "Main", level = "5.1")).reason)
	}

	@Test
	fun dolbyVision8PlaysThroughThePlainDecoderAnd7NeedsItsOwn() {
		val dolbyVision =
			film.copy(codec = VideoCodec.H265, bitDepth = 10, range = VideoRange.DOLBY_VISION, hdrVersion = "8.1")
		InstalledDecoders.video(MimeTypes.VIDEO_H265, CodecProfileLevel.HEVCProfileMain10, CodecProfileLevel.HEVCMainTierLevel51)

		assertEquals(ReasonCode.SYSTEM_SAYS_SMOOTH, judge(dolbyVision).reason)
		assertEquals(ReasonCode.VIDEO_HDR_FORMAT_UNSUPPORTED, judge(dolbyVision.copy(hdrVersion = "7")).reason)
	}

	@Test
	fun aDecoderWithoutAChipIsRoughAndAMissingCodecIsNamed() {
		InstalledDecoders.video("video/av01", CodecProfileLevel.AV1ProfileMain8, CodecProfileLevel.AV1Level51, isChip = false)

		assertEquals(ReasonCode.NO_DECODER_CHIP, judge(film.copy(codec = VideoCodec.AV1)).reason)
		assertEquals(ReasonCode.VIDEO_CODEC_MISSING, judge(film.copy(codec = VideoCodec.VP9)).reason)
	}

	@Test
	fun tenBitH264AndATooFastPictureAreRefusedByAnEightBitDecoder() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)

		assertEquals(ReasonCode.VIDEO_BIT_DEPTH_UNSUPPORTED, judge(film.copy(bitDepth = 10)).reason)
		assertEquals(ReasonCode.VIDEO_COMBINATION_UNSUPPORTED, judge(film.copy(frameRate = 60.0)).reason)
	}

	private fun versionsOf(codec: SoundCodec): List<HostAnswer<Set<String>>> =
		when (val answer = AndroidSoundDecoders().decoders(codec)) {
			is HostAnswer.Known -> answer.value.map(SoundDecoderFacts::versions)
			is HostAnswer.NotKnown -> listOf(answer)
		}

	private fun knownVersions(codec: SoundCodec): List<Set<String>?> =
		versionsOf(codec).map { versions -> (versions as? HostAnswer.Known)?.value }

	@Test
	fun aSoundDecoderNamesTheVersionsItOpens() {
		InstalledDecoders.sound("audio/vnd.dts")
		InstalledDecoders.sound("audio/eac3")
		InstalledDecoders.sound("audio/mp4a-latm", CodecProfileLevel.AACObjectLC)

		assertEquals(listOf<Set<String>?>(setOf("core")), knownVersions(SoundCodec.DTS))
		assertEquals(listOf<Set<String>?>(setOf("joc", "atmos")), knownVersions(SoundCodec.EAC3))
		assertEquals(listOf<Set<String>?>(setOf("lc")), knownVersions(SoundCodec.AAC))
		assertEquals(emptyList(), knownVersions(SoundCodec.TRUEHD))
	}

	private fun isRead(
		container: SourceContainer,
		video: VideoCodec,
		sound: SoundCodec,
	): Boolean? = (AndroidContainers().reads(container, video, sound) as? HostAnswer.Known)?.value

	@Test
	fun aTransportStreamCarriesHevcButNoAv1OrFlac() {
		assertEquals(true, isRead(SourceContainer.HLS_TS, VideoCodec.H265, SoundCodec.EAC3))
		assertEquals(false, isRead(SourceContainer.HLS_TS, VideoCodec.AV1, SoundCodec.AAC))
		assertEquals(false, isRead(SourceContainer.HLS_TS, VideoCodec.H264, SoundCodec.FLAC))
		assertEquals(true, isRead(SourceContainer.HLS_FMP4, VideoCodec.AV1, SoundCodec.FLAC))
	}

	@Test
	fun aVideoDecoderTellsWhetherItTunnels() {
		InstalledDecoders.video("video/avc", profile = 8, level = 4096)

		val found = AndroidVideoDecoders().decoders(VideoCodec.H264) as HostAnswer.Known
		assertEquals(false, (found.value.single().tunnels as HostAnswer.Known).value)
	}

	@Test
	fun dashIsOnlyOpenedWhenTheAppBringsItsModuleAndM2tsNever() {
		fun opened(hasDash: Boolean): List<SourceContainer> =
			(AndroidContainers(hasDash).containers() as HostAnswer.Known).value

		assertEquals(true, SourceContainer.DASH in opened(hasDash = true))
		assertEquals(false, SourceContainer.DASH in opened(hasDash = false))
		assertEquals(false, SourceContainer.M2TS in opened(hasDash = true))
	}
}
