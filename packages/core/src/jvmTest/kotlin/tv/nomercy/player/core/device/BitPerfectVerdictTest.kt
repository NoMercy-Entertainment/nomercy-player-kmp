// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.UnconfiguredPlatform
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a sound file is told before and while it plays on a USB converter that takes it unmixed. */
class BitPerfectVerdictTest {
	private val converter: DeviceHost =
		CaseDevice(
			checkNotNull(checkNotNull(handshakeResource("cases.json")["devices"]).jsonObject["android_usb_dac"]).jsonObject,
			now = emptyList(),
		)

	private class Engine(
		state: BitPerfectState,
	) : FakeMediaBackend() {
		override val bitPerfectState: StateFlow<BitPerfectState> = MutableStateFlow(state)
	}

	private suspend fun heard(
		isWished: Boolean,
		reason: BitPerfectReason,
		bitDepth: Int = 16,
	): Pair<AcceptedAnswer?, ReasonCode?> {
		val player =
			ComposedPlayer(
				backend = Engine(BitPerfectState(isWished, reason)),
				storage = InMemoryStorage(),
				platform =
					object : Platform by UnconfiguredPlatform {
						override val deviceHost: DeviceHost = converter
					},
			)
		val track = SoundFacts(SoundCodec.FLAC, channels = 2, sampleRateHz = 44_100, bitDepth = bitDepth)
		val file = SourceVersion("flac", "https://example.com/track.flac", SourceContainer.FLAC, sound = listOf(track))
		val verdict: Verdict? = player.judge(file)[Part.SOUND_OUTPUT]
		return (verdict as? Verdict.Accepted)?.answer to verdict?.reason
	}

	@Test
	fun theWishAloneSaysThatItPlaysAndNeverThatItIsUntouched() =
		runTest {
			val expected: Pair<AcceptedAnswer, ReasonCode> = AcceptedAnswer.PLAYS_WELL to ReasonCode.OUTPUT_PLAYS

			assertEquals(expected, heard(isWished = true, BitPerfectReason.NOTHING_PLAYS))
		}

	@Test
	fun onlyAnActiveStateIsCalledBitPerfect() =
		runTest {
			val expected: Pair<AcceptedAnswer, ReasonCode> = AcceptedAnswer.PLAYS_WELL to ReasonCode.OUTPUT_BIT_PERFECT

			assertEquals(expected, heard(isWished = true, BitPerfectReason.ACTIVE))
		}

	@Test
	fun withoutAWishOrAnEngineThatCanTheMixerRateDecides() =
		runTest {
			val resampled: Pair<AcceptedAnswer, ReasonCode> = AcceptedAnswer.PLAYS to ReasonCode.OUTPUT_RESAMPLED

			assertEquals(resampled, heard(isWished = false, BitPerfectReason.TURNED_OFF))
			assertEquals(resampled, heard(isWished = true, BitPerfectReason.PLATFORM_CANNOT))
		}

	@Test
	fun aDepthThatIsNeverSentUnmixedIsNotPromised() =
		runTest {
			val resampled: Pair<AcceptedAnswer, ReasonCode> = AcceptedAnswer.PLAYS to ReasonCode.OUTPUT_RESAMPLED

			assertEquals(resampled, heard(isWished = true, BitPerfectReason.NOTHING_PLAYS, bitDepth = 32))
		}
}
