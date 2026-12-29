// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.ports.FakeLibMpv
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val VERSION: String = "mpv 0.40"

class DesktopDeviceHostTest {
	private val mpvFacts =
		MpvFacts(
			version = VERSION,
			decoders =
				listOf(
					MpvDecoder("hevc", "hevc"),
					MpvDecoder("h264", "h264"),
					MpvDecoder("av1", "libdav1d"),
					MpvDecoder("dts", "dca"),
					MpvDecoder("aac", "aac"),
					MpvDecoder("pcm_s16le", "pcm_s16le"),
				),
			demuxers = setOf("matroska", "webm", "mov", "mp4", "hls", "mpegts"),
			hardwareDecoding = "no",
		)
	private val host = DesktopDeviceHost(SilentSystem) { mpvFacts }

	private val film =
		VideoFacts(
			codec = VideoCodec.H265,
			width = 3840,
			height = 2160,
			profile = "Main 10",
			bitDepth = 10,
			chroma = Chroma.YUV420,
			frameRate = 60.0,
			range = VideoRange.SDR,
			isInterlaced = false,
		)

	private fun judged(
		device: DeviceHost,
		video: VideoFacts = film,
	): Map<Part, Verdict> =
		SourceJudge(device).judge(
			SourceVersion(
				id = "a",
				url = "a.mkv",
				container = SourceContainer.MKV,
				video = video,
				sound = listOf(SoundFacts(SoundCodec.DTS, channels = 6)),
			),
		)

	@Test
	fun aHostAskedBeforeTheLibraryWasThereAsksAgain() {
		var arrived: MpvFacts? = null
		val early = DesktopDeviceHost(SilentSystem) { arrived }

		val before: String = early.name
		arrived = mpvFacts

		assertEquals(true, before.endsWith("no mpv"))
		assertEquals(true, early.name.endsWith(VERSION))
		assertEquals(judged(host)[Part.VIDEO_DECODER], judged(early)[Part.VIDEO_DECODER])
	}

	@Test
	fun aCodecMpvDecodesOnTheProcessorIsAYes() {
		val verdict: Verdict = judged(host).getValue(Part.VIDEO_DECODER)

		assertEquals(
			Verdict.Accepted(
				AcceptedAnswer.PLAYS_WELL,
				ReasonCode.SYSTEM_SAYS_YES,
				Proof.Asked("mpv hwdec", "no: decoded by the processor"),
			),
			verdict,
		)
	}

	@Test
	fun aCodecWithoutADecoderIsMissing() {
		val verdict: Verdict = judged(host, film.copy(codec = VideoCodec.VC1)).getValue(Part.VIDEO_DECODER)

		assertEquals(ReasonCode.VIDEO_CODEC_MISSING, verdict.reason)
	}

	@Test
	fun theContainerAndSoundDecoderComeFromMpv() {
		val verdicts: Map<Part, Verdict> = judged(host)

		assertEquals(ReasonCode.SYSTEM_SAYS_YES, verdicts.getValue(Part.CONTAINER).reason)
		assertEquals(ReasonCode.SYSTEM_SAYS_YES, verdicts.getValue(Part.SOUND_DECODER).reason)
		assertEquals(HostAnswer.Known(false, Proof.Asked("mpv demuxers", "avi")), reads(SourceContainer.AVI))
	}

	private fun reads(container: SourceContainer): HostAnswer<Boolean> =
		host.reads(container, VideoCodec.H264, sound = null)

	@Test
	fun thePictureShownIsNeverHdrAndHdrIsBroughtToNormalColor() {
		val screen: ScreenFacts = host.screen()

		assertEquals(emptySet(), screen.ranges.orNull())
		assertEquals(true, screen.mapsRange.orNull())
	}

	@Test
	fun nothingIsSaidAboutTheSoundOutputAndPassthroughStaysOff() {
		val output: SoundOutputFacts = host.soundOutput()

		assertNull(output.passthrough.orNull())
		assertNull(output.maxChannels.orNull())
	}

	@Test
	fun aDeviceWhoseMpvGivesNoAnswerStaysNotKnown() {
		val silent = DesktopDeviceHost(SilentSystem) { null }

		assertNull(silent.videoDecoders.decoders(VideoCodec.H264).orNull())
		assertNull(silent.containers().orNull())
	}

	@Test
	fun theOlderProfileIsFilledFromTheSameAnswers() {
		val profile: DeviceDecodeProfile = desktopDecodeProfile(host, DesktopScreenSize(1920, 1080))

		assertEquals(listOf(DecodeCodec.H264, DecodeCodec.H265, DecodeCodec.AV1), profile.video.map { it.codec })
		val h265: VideoCodecCapability = profile.video[1]
		assertEquals(listOf(VideoProfileName.MAIN, VideoProfileName.MAIN10), h265.profiles)
		assertEquals(12, h265.maxBitDepth)
		assertEquals(120, h265.maxFramerate)
		assertEquals(1920, h265.maxWidth)
		assertEquals(1080, h265.maxHeight)
		assertEquals(4, h265.hdrFormats.size)
		assertEquals(false, profile.supportsHdr)
		assertEquals(listOf(DecodeCodec.AAC, DecodeCodec.DTS), profile.audio.map { it.codec })
		assertEquals(listOf(8, 8), profile.audio.map { it.maxChannels })
		assertEquals(
			setOf(DecodeContainer.HLS, DecodeContainer.MP4, DecodeContainer.WEBM, DecodeContainer.TS, DecodeContainer.MKV),
			profile.containers.toSet(),
		)
	}

	@Test
	fun mpvIsAskedForItsDecodersDemuxersAndHardwarePath() {
		val mpv =
			FakeLibMpv(
				mapOf(
					"mpv-version" to VERSION,
					"decoder-list/count" to "2",
					"decoder-list/0/codec" to "h264",
					"decoder-list/0/driver" to "h264",
					"decoder-list/1/codec" to "aac",
					"decoder-list/1/driver" to "aac_fixed",
					"demuxer-lavf-list" to "matroska,webm,mpegts",
					"hwdec" to "no",
				),
			)

		assertEquals(
			MpvFacts(
				version = VERSION,
				decoders = listOf(MpvDecoder("h264", "h264"), MpvDecoder("aac", "aac_fixed")),
				demuxers = setOf("matroska", "webm", "mpegts"),
				// The facts are read with the player's own options, not mpv's default.
				hardwareDecoding = "auto-copy-safe",
			),
			readMpvFacts(mpv.library),
		)
	}

	@Test
	fun theReasonSaysNoChipOnlyWhenTheComputerHasNone() {
		val withoutChip: VideoDecoderFacts =
			checkNotNull(host.videoDecoders.decoders(VideoCodec.H265).orNull())
				.single()
				.copy(hasChipOnBoard = HostAnswer.Known(false, Proof.Asked("test", "none")))
		val device =
			object : DeviceHost by host {
				override val videoDecoders =
					object : VideoDecoderHost {
						override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> =
							HostAnswer.Known(listOf(withoutChip), Proof.NotKnown)
					}
			}

		assertEquals(ReasonCode.NO_DECODER_CHIP, judged(device).getValue(Part.VIDEO_DECODER).reason)
	}
}
