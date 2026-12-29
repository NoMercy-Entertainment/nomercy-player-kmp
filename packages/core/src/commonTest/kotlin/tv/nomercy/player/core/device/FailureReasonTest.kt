// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Chapter 6 of the contract: an error looks at the verdicts first. */
class FailureReasonTest {
	private val film =
		SourceVersion(
			id = "v:film",
			url = "/film/master.m3u8",
			container = SourceContainer.HLS_FMP4,
			video = VideoFacts(VideoCodec.H265, 3840, 2160, frameRate = 24.0, bitDepth = 10, range = VideoRange.HDR10),
			sound = listOf(SoundFacts(SoundCodec.DTS, channels = 6)),
		)
	private val good: Verdict = playsWell(ReasonCode.SYSTEM_SAYS_SMOOTH, Proof.NotKnown)

	private fun no(
		reason: ReasonCode,
		property: String = PropertyName.RANGE,
	): Verdict = refusedValue(reason, RefusalScope.Property(property, factOf("hdr10"), factOf("sdr")), Proof.NotKnown)

	private fun refusal(
		reported: ReasonCode,
		vararg answers: Pair<Part, Verdict>,
		isSoundDecoder: Boolean = false,
	): SourceRefused? =
		JudgedSource(film, SOURCE_PARTS.associateWith { good } + answers)
			.refusalAfter(MeasuredFailure(film.id, reported, atSeconds = 312.0, isSoundDecoder))

	private fun SourceRefused?.named(): Pair<Part?, ReasonCode>? = this?.let { it.part to it.verdict.reason }

	@Test
	fun aDecodeErrorOfAStreamTheEngineDidNotNameBlamesNoPart() {
		val doubt = Part.SCREEN to notKnown(ReasonCode.SYSTEM_NO_ANSWER)
		val judged = JudgedSource(film, SOURCE_PARTS.associateWith { good } + doubt)
		val unnamed =
			MeasuredFailure(film.id, ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 312.0, isStreamUnknown = true)

		assertEquals(null to ReasonCode.MEASURED_DECODE_ERROR, judged.refusalAfter(unnamed).named())
	}

	@Test
	fun anHdrFilmOnAScreenWithoutHdrIsRefusedByTheScreenAndNotByTheDecoder() {
		val refused = refusal(ReasonCode.MEASURED_DECODE_ERROR, Part.SCREEN to no(ReasonCode.SCREEN_NO_HDR))

		assertEquals(SourceRefused(film.id, Part.SCREEN, no(ReasonCode.SCREEN_NO_HDR), atSeconds = 312.0), refused)
	}

	@Test
	fun withoutANoTheFailureItselfIsTheReasonWithEveryValue() {
		val refused = refusal(ReasonCode.MEASURED_DECODE_ERROR)

		val scope = RefusalScope.Combination(checkNotNull(film.video).combinedValues())
		val measured = Verdict.Refused(scope, ReasonCode.MEASURED_DECODE_ERROR, Proof.Measured(312.0))
		assertEquals(SourceRefused(film.id, Part.VIDEO_DECODER, measured, atSeconds = 312.0), refused)
	}

	@Test
	fun aSlowLineAndAHotDeviceExplainNoFailure() {
		val refused =
			refusal(
				ReasonCode.MEASURED_BLACK_PICTURE,
				Part.LINE to no(ReasonCode.LINE_TOO_SLOW),
				Part.VIDEO_DECODER to no(ReasonCode.DEVICE_HOT, PropertyName.HEAT),
			)

		assertEquals(Part.VIDEO_DECODER to ReasonCode.MEASURED_BLACK_PICTURE, refused.named())
	}

	@Test
	fun aPartInDoubtIsNamedAndTheMeasuredReasonStays() {
		val doubt = Part.SCREEN to notKnown(ReasonCode.SYSTEM_NO_ANSWER)
		val container = Part.CONTAINER to notKnown(ReasonCode.SYSTEM_NO_ANSWER)

		val refused = refusal(ReasonCode.MEASURED_BLACK_PICTURE, doubt, container)
		assertEquals(Part.SCREEN to ReasonCode.MEASURED_BLACK_PICTURE, refused.named())
	}

	@Test
	fun aMissingSoundDecoderExplainsSoundOnlyWhenTheOutputDoesNotTakeIt() {
		val decoder = Part.SOUND_DECODER to no(ReasonCode.SOUND_CODEC_MISSING)
		val output = Part.SOUND_OUTPUT to no(ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED)

		assertEquals(
			Part.SOUND_DECODER to ReasonCode.SOUND_CODEC_MISSING,
			refusal(ReasonCode.MEASURED_NO_SOUND, decoder, output).named(),
		)
		assertEquals(
			Part.SOUND_OUTPUT to ReasonCode.MEASURED_NO_SOUND,
			refusal(ReasonCode.MEASURED_NO_SOUND, decoder).named(),
		)
		assertEquals(
			Part.VIDEO_DECODER to ReasonCode.MEASURED_DECODE_ERROR,
			refusal(ReasonCode.MEASURED_DECODE_ERROR, decoder, output).named(),
		)
	}

	@Test
	fun aSoundDecoderThatStopsDoesNotBlameThePicture() {
		val screen = Part.SCREEN to no(ReasonCode.SCREEN_NO_HDR)

		assertEquals(
			Part.SOUND_DECODER to ReasonCode.MEASURED_DECODE_ERROR,
			refusal(ReasonCode.MEASURED_DECODE_ERROR, screen, isSoundDecoder = true).named(),
		)
	}

	@Test
	fun aFaultOfTheNetworkOrTheFileBlamesNoPart() {
		val screen = Part.SCREEN to no(ReasonCode.SCREEN_NO_HDR)

		assertNull(refusal(ReasonCode.NETWORK_UNREACHABLE, screen))
		assertNull(refusal(ReasonCode.SOURCE_CORRUPT, screen))
		assertNull(refusal(ReasonCode.UNEXPLAINED_ERROR))
		assertEquals(Part.SCREEN to ReasonCode.SCREEN_NO_HDR, refusal(ReasonCode.UNEXPLAINED_ERROR, screen).named())
	}

	@Test
	fun aScreenThatRefusesProtectedVideoIsARefusalOfThisMomentWithoutValues() {
		val decoder = Part.VIDEO_DECODER to no(ReasonCode.VIDEO_BIT_DEPTH_UNSUPPORTED, PropertyName.BIT_DEPTH)
		val refused = refusal(ReasonCode.SCREEN_HDCP_MISSING, decoder)

		val scope = RefusalScope.Property(PropertyName.HDCP, source = null, device = null, isTemporary = true)
		val verdict = Verdict.Refused(scope, ReasonCode.SCREEN_HDCP_MISSING, Proof.Measured(312.0))
		assertEquals(SourceRefused(film.id, Part.SCREEN, verdict, atSeconds = 312.0), refused)
	}

	@Test
	fun aTakenDecoderIsARefusalOfThisMomentAndAMissingOneIsAboutTheCodec() {
		val taken: Verdict? = refusal(ReasonCode.DECODERS_IN_USE)?.verdict
		val free = RefusalScope.Property(PropertyName.FREE_DECODERS, factOf(1), factOf(0), isTemporary = true)
		assertEquals(free, (taken as? Verdict.Refused)?.scope)

		val missing: Verdict? = refusal(ReasonCode.VIDEO_CODEC_MISSING)?.verdict
		assertEquals(RefusalScope.Codec, (missing as? Verdict.Refused)?.scope)
	}
}
