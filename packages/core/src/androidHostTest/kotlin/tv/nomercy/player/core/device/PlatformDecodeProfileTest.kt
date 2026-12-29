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
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.ports.PlatformContext
import tv.nomercy.player.core.ports.PlatformEnvironment
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a server that only knows the older shape hears about this device. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatformDecodeProfileTest {
	@BeforeTest
	fun installTheContext() {
		InstalledDecoders.forget()
		PlatformEnvironment.install(PlatformContext(ApplicationProvider.getApplicationContext<Context>()))
	}

	@AfterTest
	fun forgetTheDevice() {
		InstalledDecoders.forget()
		PlatformEnvironment.reset()
	}

	private fun installHevc(profile: Int) =
		InstalledDecoders.video(
			MimeTypes.VIDEO_H265,
			profile,
			CodecProfileLevel.HEVCMainTierLevel51,
			largest = 3840 to 2160,
		)

	private fun claimed(codec: String): VideoCodecCapability = platformDecodeProfile().video.single { it.codec == codec }

	@Test
	fun androidAdvertisesAndChoosesTheH264AacMp4ForDirectPlay() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
		InstalledDecoders.sound(MimeTypes.AUDIO_AAC, CodecProfileLevel.AACObjectLC)
		val version =
			SourceVersion(
				id = "direct-mp4",
				url = "https://example.com/film.mp4",
				container = SourceContainer.MP4,
				video = VideoFacts(VideoCodec.H264, 1280, 720),
				sound = listOf(SoundFacts(SoundCodec.AAC)),
			)
		val host = AndroidDeviceHost(ApplicationProvider.getApplicationContext())
		val result = SourceChooser(host).choose(SourceOffer("mp4-offer", listOf(version), emptyList()))

		assertEquals(true, DecodeContainer.MP4 in platformDecodeProfile().containers)
		assertEquals(ReasonCode.SYSTEM_SAYS_YES, result.verdicts[version.id]?.get(Part.CONTAINER)?.reason)
		assertEquals(SourceDecision.Play(version, 0.0), result.decision)
	}

	@Test
	fun theLargestPictureIsTheOneTheDecoderNames() {
		installHevc(CodecProfileLevel.HEVCProfileMain)

		val hevc: VideoCodecCapability = claimed(DecodeCodec.H265)
		assertEquals(3840 to 2160, hevc.maxWidth to hevc.maxHeight)
	}

	@Test
	fun anUnrecognizedHevcProfileDoesNotAdvertiseAnyHdrFormat() {
		installHevc(profile = 0)

		val profile = platformDecodeProfile()
		val hevc = profile.video.single { it.codec == DecodeCodec.H265 }

		assertEquals(emptyList(), hevc.hdrFormats)
		assertEquals(false, profile.supportsHdr)
	}

	@Test
	fun hdrIsClaimedOnANormalScreenBecauseItIsShownInNormalColor() {
		installHevc(CodecProfileLevel.HEVCProfileMain10)

		val hevc: VideoCodecCapability = claimed(DecodeCodec.H265)
		assertEquals(10, hevc.maxBitDepth)
		assertEquals(listOf(HdrFormat.HDR10, HdrFormat.HDR10_PLUS, HdrFormat.HLG), hevc.hdrFormats)
		assertEquals(true, platformDecodeProfile().supportsHdr)
	}

	@Test
	fun anEightBitDecoderClaimsNoHdr() {
		installHevc(CodecProfileLevel.HEVCProfileMain)

		val hevc: VideoCodecCapability = claimed(DecodeCodec.H265)
		assertEquals(8, hevc.maxBitDepth)
		assertEquals(emptyList(), hevc.hdrFormats)
	}

	@Test
	fun h264IsTheFirstCodecAServerIsToldAbout() {
		installHevc(CodecProfileLevel.HEVCProfileMain)
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)

		assertEquals(listOf(DecodeCodec.H264, DecodeCodec.H265), platformDecodeProfile().video.map { it.codec })
	}

	@Test
	fun eightBitChipsClaimEightBits() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
		installHevc(CodecProfileLevel.HEVCProfileMain)

		assertEquals(listOf(8, 8), platformDecodeProfile().video.map { it.maxBitDepth })
	}

	@Test
	fun mainTenHevcDoesNotGrantTenBitToAnAvcHighDecoder() {
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel41)
		installHevc(CodecProfileLevel.HEVCProfileMain10)

		val advertised = platformDecodeProfile().video.associate { it.codec to it.maxBitDepth }

		assertEquals(8, advertised[DecodeCodec.H264])
		assertEquals(10, advertised[DecodeCodec.H265])
	}

	@Test
	fun onlyContainersThePlayerOpensAreClaimed() {
		val opened =
			listOf(DecodeContainer.HLS, DecodeContainer.MP4, DecodeContainer.MKV, DecodeContainer.WEBM, DecodeContainer.TS)

		assertEquals(opened, platformDecodeProfile().containers)
	}

	@Test
	fun surroundThatIsDecodedIsClaimedAndSoundWithoutADecoderIsNot() {
		InstalledDecoders.sound(MimeTypes.AUDIO_AAC, CodecProfileLevel.AACObjectLC)

		val sound: List<AudioCodecCapability> = platformDecodeProfile().audio
		assertEquals(listOf(DecodeCodec.AAC), sound.map { it.codec })
		// Android names no limit of its own for AAC; the question stops at 22.2.
		assertEquals(24, sound.single().maxChannels)
		assertEquals(true to false, sound.single().decode to sound.single().passthrough)
	}
}
