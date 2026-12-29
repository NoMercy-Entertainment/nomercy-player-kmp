// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.ports.defaultPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val HEVC_MAIN = "hvc1.1.6.L150.B0"
private const val HEVC_MAIN10 = "hvc1.2.4.L120.B0"
private const val HEVC_CHIP: UInt = 0x68766331u

class AppleDeviceHostTest {
	@Test
	fun aHotDeviceOrOneSavingPowerIsUnderStrain() {
		val host = AppleDeviceHost(FakeAppleSystem(strained = setOf(DeviceStrain.HEAT, DeviceStrain.POWER)))

		assertEquals(setOf(DeviceStrain.HEAT, DeviceStrain.POWER), host.strains())
		assertEquals(emptySet(), AppleDeviceHost(FakeAppleSystem()).strains())
	}

	private val phone =
		FakeAppleSystem(
			codecs = setOf(HEVC_MAIN, HEVC_MAIN10),
			types = listOf("video/mp4", "application/vnd.apple.mpegurl", "text/unknown"),
			chips = setOf(HEVC_CHIP),
		)

	private fun decoder(system: AppleSystem): VideoDecoderFacts? =
		AppleDeviceHost(system)
			.videoDecoders
			.decoders(VideoCodec.H265)
			.orNull()
			?.singleOrNull()

	private fun screenVerdict(
		system: AppleSystem,
		range: VideoRange,
	): Verdict? =
		SourceJudge(AppleDeviceHost(system))
			.judge(askedSource(video = smallHdrPicture(VideoCodec.H265, range, null)))[Part.SCREEN]

	@Test
	fun thePlayerAsksAnAppleHostByDefault() {
		assertIs<AppleDeviceHost>(defaultPlatform().deviceHost)
	}

	@Test
	fun aDecoderSaysWhatTheSystemAnswersAndNothingMore() {
		val facts: VideoDecoderFacts = assertNotNull(decoder(phone))

		assertEquals(true, facts.isChip.orNull())
		assertEquals(setOf(8, 10), facts.bitDepths.orNull())
		assertEquals(setOf("main", "main10"), facts.profiles.orNull())
		assertTrue(facts.limits.longestSide(isPortrait = false) is HostAnswer.NotKnown)
		assertTrue(facts.limits.frameRate() is HostAnswer.NotKnown)
		assertTrue(facts.limits.pace(3840, 2160, 60.0) is HostAnswer.NotKnown)
		assertTrue(facts.chroma is HostAnswer.NotKnown)
	}

	@Test
	fun aCodecTheSystemDoesNotPlayHasNoDecoder() {
		val answer = AppleDeviceHost(phone).videoDecoders.decoders(VideoCodec.AV1)

		assertEquals(emptyList(), answer.orNull())
	}

	@Test
	fun theContainersAreTheOnesTheSystemNames() {
		val containers = AppleDeviceHost(phone).containers().orNull().orEmpty()

		assertEquals(setOf(SourceContainer.MP4, SourceContainer.HLS_TS, SourceContainer.HLS_FMP4), containers.toSet())
	}

	@Test
	fun aScreenWithoutHdrMapsAnHdrPictureDown() {
		assertEquals(ReasonCode.SCREEN_RANGE_MAPPED, screenVerdict(phone, VideoRange.HDR10)?.reason)
	}

	@Test
	fun aScreenEligibleForHdrShowsIt() {
		val hdrPhone = FakeAppleSystem(codecs = setOf(HEVC_MAIN10), isHdr = true)

		assertEquals(ReasonCode.SCREEN_SHOWS_RANGE, screenVerdict(hdrPhone, VideoRange.HDR10)?.reason)
		assertEquals(ReasonCode.SCREEN_SHOWS_BASE_RANGE, screenVerdict(hdrPhone, VideoRange.HDR10_PLUS)?.reason)
	}

	@Test
	fun theNameChangesWithTheMachineAndTheSystem() {
		assertEquals("a phone, version 1", AppleDeviceHost(phone).name)
	}
}
