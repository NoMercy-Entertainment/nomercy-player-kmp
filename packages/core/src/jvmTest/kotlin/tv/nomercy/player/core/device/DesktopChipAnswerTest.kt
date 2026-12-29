// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.ports.DecodedPicture
import tv.nomercy.player.core.ports.DecodingWitness
import tv.nomercy.player.core.ports.FakeLibMpv
import tv.nomercy.player.core.ports.MpvVideoBackend
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HEVC: String = "hevc"
private const val ON_CHIP: String = "d3d11va-copy"
private const val SOURCE: String = "mpv hwdec-current"

class DesktopChipAnswerTest {
	private val facts =
		MpvFacts(
			version = "mpv 0.40",
			decoders = listOf(MpvDecoder(HEVC, HEVC), MpvDecoder("av1", "libdav1d")),
			demuxers = setOf("matroska"),
			hardwareDecoding = "auto-copy-safe",
		)
	private val computer =
		object : DesktopSystem by SilentSystem {
			override fun chip(): Map<VideoCodec, Boolean> = mapOf(VideoCodec.H265 to true, VideoCodec.AV1 to false)
		}
	private val host = DesktopDeviceHost(computer) { facts }

	private val picture = DecodedPicture(HEVC, 1920, 1080, 10)

	private fun film(
		codec: VideoCodec = VideoCodec.H265,
		bitDepth: Int = 10,
	): VideoFacts = VideoFacts(codec = codec, width = 1920, height = 1080, bitDepth = bitDepth, range = VideoRange.SDR)

	private fun verdict(video: VideoFacts): Verdict =
		SourceJudge(host)
			.judge(SourceVersion(id = "a", url = "a.mkv", container = SourceContainer.MKV, video = video))
			.getValue(Part.VIDEO_DECODER)

	private fun proofOf(video: VideoFacts): Proof = (verdict(video) as Verdict.Accepted).proof

	@Test
	fun aPictureThatPlayedOnTheChipIsAnsweredWithItsPath() {
		host.decoded(picture, ON_CHIP)

		assertEquals(Proof.Asked(SOURCE, ON_CHIP), proofOf(film()))
	}

	@Test
	fun aPictureThatPlayedOnTheProcessorSaysSoThoughTheComputerHasAChip() {
		host.decoded(picture, "no")

		assertEquals(ReasonCode.SYSTEM_SAYS_YES, verdict(film()).reason)
		assertEquals(Proof.Asked(SOURCE, "no"), proofOf(film()))
	}

	@Test
	fun whatOneBitDepthShowedIsNotSaidOfAnother() {
		host.decoded(picture, ON_CHIP)

		assertEquals(Proof.NotKnown, proofOf(film(bitDepth = 8)))
	}

	@Test
	fun aCodecTheComputerHasNoDecoderChipForIsOnTheProcessorBeforeItEverPlayed() {
		assertEquals(ReasonCode.NO_DECODER_CHIP, verdict(film(codec = VideoCodec.AV1)).reason)
	}

	@Test
	fun thePlayerTellsWhatDecodedThePictureItPlays() {
		val told = LinkedBlockingQueue<Pair<DecodedPicture, String>>()
		val witness =
			object : DecodingWitness {
				override fun decoded(
					picture: DecodedPicture,
					path: String,
				) {
					told.offer(picture to path)
				}
			}
		val mpv =
			FakeLibMpv(
				mapOf(
					"hwdec-current" to ON_CHIP,
					"video-format" to HEVC,
					"video-params/w" to "1920",
					"video-params/h" to "1080",
					"video-dec-params/pixelformat" to "p010",
				),
			)

		val backend = MpvVideoBackend(mpv.library, witness)
		val first: Pair<DecodedPicture, String>? = told.poll(5, TimeUnit.SECONDS)
		backend.release()

		assertEquals(picture to ON_CHIP, first)
	}
}
