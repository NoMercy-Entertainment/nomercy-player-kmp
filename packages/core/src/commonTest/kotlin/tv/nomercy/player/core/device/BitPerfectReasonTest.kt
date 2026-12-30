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

private val CD = PcmFormat(bitDepth = 16, sampleRateHz = 44_100, channels = 2)
private val STUDIO = PcmFormat(bitDepth = 24, sampleRateHz = 96_000, channels = 2)

class BitPerfectReasonTest {
	private fun converter(
		vararg taken: PcmFormat,
		granted: PcmFormat? = taken.firstOrNull(),
	) = BitPerfectRoute(SoundOutputType.USB, taken.toSet(), granted)

	private fun unchanged(format: PcmFormat) = PlayedSound(format, format, format.bitDepth)

	private fun reason(
		route: BitPerfectRoute?,
		sound: PlayedSound?,
	): BitPerfectReason = bitPerfectReason(isWished = true, route, sound)

	@Test
	fun aRouteChangeOrModifiedSignalEndsVerifiedDelivery() {
		val output = converter(STUDIO)
		val original = unchanged(STUDIO)
		val resampled = original.copy(delivered = STUDIO.copy(sampleRateHz = 48_000))
		assertEquals(BitPerfectReason.ACTIVE, reason(output, original))
		assertEquals(BitPerfectReason.FORMAT_CHANGED, reason(output, resampled))
		for (change in listOf(BitPerfectReason.SOFTWARE_GAIN, BitPerfectReason.OTHER_SOUND)) {
			assertEquals(change, reason(output, original.copy(changes = setOf(change))))
		}
		assertEquals(BitPerfectReason.OUTPUT_NOT_KNOWN, reason(output.copy(type = SoundOutputType.UNKNOWN), original))
		assertEquals(BitPerfectReason.NOT_GRANTED, reason(output.copy(granted = null), original))
		assertEquals(BitPerfectReason.ACTIVE, reason(output, original))
	}

	@Test
	fun soundThatTheConverterTakesAsItIsPlaysUnchanged() {
		listOf(CD, STUDIO, STUDIO.copy(channels = 1)).forEach { format ->
			assertEquals(BitPerfectReason.ACTIVE, reason(converter(format), unchanged(format)))
		}
	}

	@Test
	fun lossySoundWithoutADepthOfItsOwnPlaysUnchangedToo() {
		assertEquals(BitPerfectReason.ACTIVE, reason(converter(CD), PlayedSound(CD, CD)))
	}

	@Test
	fun theWishAloneIsNeverActive() {
		assertEquals(BitPerfectReason.PLATFORM_CANNOT, reason(route = null, unchanged(CD)))
		assertEquals(BitPerfectReason.NOTHING_PLAYS, reason(converter(CD), sound = null))
		assertEquals(
			BitPerfectReason.TURNED_OFF,
			bitPerfectReason(isWished = false, converter(CD), unchanged(CD)),
		)
	}

	@Test
	fun onlyAUsbOutputCounts() {
		val reasons: Map<SoundOutputType, BitPerfectReason> =
			SoundOutputType.entries.associateWith { type -> reason(converter(CD).copy(type = type), unchanged(CD)) }
		assertEquals(
			mapOf(
				SoundOutputType.SPEAKER to BitPerfectReason.OUTPUT_NOT_USB,
				SoundOutputType.HEADPHONES to BitPerfectReason.OUTPUT_NOT_USB,
				SoundOutputType.CAST to BitPerfectReason.OUTPUT_NOT_USB,
				SoundOutputType.HDMI to BitPerfectReason.OUTPUT_NOT_USB,
				SoundOutputType.USB to BitPerfectReason.ACTIVE,
				SoundOutputType.BLUETOOTH to BitPerfectReason.OUTPUT_NOT_USB,
				SoundOutputType.UNKNOWN to BitPerfectReason.OUTPUT_NOT_KNOWN,
			),
			reasons,
		)
	}

	@Test
	fun floatAndSurroundAreNotClaimedEvenWhenTheConverterTakesThem() {
		val float = PcmFormat(bitDepth = 32, sampleRateHz = 96_000, channels = 2, isFloat = true)
		val surround: PcmFormat = STUDIO.copy(channels = 6)
		listOf(float, surround).forEach { format ->
			assertEquals(BitPerfectReason.FORMAT_NOT_COVERED, reason(converter(format), unchanged(format)))
		}
		assertEquals(BitPerfectReason.FORMAT_NOT_COVERED, reason(converter(CD), PlayedSound(null, null)))
	}

	@Test
	fun aDecoderThatDropsBitsIsNotUnchanged() {
		val cut: PcmFormat = STUDIO.copy(bitDepth = 16)
		assertEquals(BitPerfectReason.FORMAT_CHANGED, reason(converter(cut), PlayedSound(cut, cut, fileBitDepth = 24)))
		assertEquals(BitPerfectReason.FORMAT_CHANGED, reason(converter(cut), PlayedSound(STUDIO, cut)))
	}

	@Test
	fun aConverterWithOnlyAnotherRateOrA32BitContainerIsNotActive() {
		listOf(STUDIO.copy(sampleRateHz = 48_000), STUDIO.copy(bitDepth = 32)).forEach { other ->
			assertEquals(BitPerfectReason.FORMAT_NOT_TAKEN, reason(converter(other), unchanged(STUDIO)))
		}
	}

	@Test
	fun aMixerSetToAnotherFormatOrToNothingIsNotActive() {
		assertEquals(BitPerfectReason.NOT_GRANTED, reason(converter(CD, granted = null), unchanged(CD)))
		assertEquals(BitPerfectReason.NOT_GRANTED, reason(converter(CD, STUDIO, granted = STUDIO), unchanged(CD)))
	}

	@Test
	fun everythingThatChangesTheSoundEndsIt() {
		val changes: List<BitPerfectReason> =
			listOf(
				BitPerfectReason.CROSSFADE,
				BitPerfectReason.SOFTWARE_GAIN,
				BitPerfectReason.EFFECTS,
				BitPerfectReason.SPEED,
				BitPerfectReason.OFFLOAD,
				BitPerfectReason.OTHER_SOUND,
			)
		changes.forEach { change ->
			assertEquals(change, reason(converter(CD), unchanged(CD).copy(changes = setOf(change))))
		}
	}
}
