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

class MixChannelsTest {
	private fun known(channels: Int): HostAnswer<Int> = HostAnswer.Known(channels, Proof.NotKnown)

	/** An output that takes eight channels, with the sound mixed to [mix] now. */
	private fun device(mix: HostAnswer<Int>): DeviceHost =
		object : DeviceHost by UnaskedDeviceHost {
			override fun soundOutput(): SoundOutputFacts =
				UnaskedDeviceHost.soundOutput().copy(maxChannels = known(8), mixChannels = mix)
		}

	private fun outputReason(mix: HostAnswer<Int>): ReasonCode? {
		val source =
			SourceVersion(
				"v:0",
				"https://example.com/film.mp4",
				SourceContainer.MP4,
				sound = listOf(SoundFacts(SoundCodec.AAC, channels = 6)),
			)
		return SourceJudge(device(mix)).judge(source)[Part.SOUND_OUTPUT]?.reason
	}

	@Test
	fun aTrackWithMoreChannelsThanTheMixIsDownmixed() {
		assertEquals(ReasonCode.OUTPUT_DOWNMIXED, outputReason(mix = known(2)))
	}

	@Test
	fun aMixNobodyNamesLeavesTheOutputToAnswer() {
		val reason: ReasonCode? = outputReason(mix = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER))

		assertEquals(ReasonCode.OUTPUT_PLAYS, reason)
	}
}
