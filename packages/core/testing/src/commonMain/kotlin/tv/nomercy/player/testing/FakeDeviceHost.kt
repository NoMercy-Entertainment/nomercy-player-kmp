// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.DeviceStrain
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.Restriction
import tv.nomercy.player.core.device.ScreenFacts
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundDecoderFacts
import tv.nomercy.player.core.device.SoundDecoderHost
import tv.nomercy.player.core.device.SoundOutputFacts
import tv.nomercy.player.core.device.SoundOutputType
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoDecoderFacts
import tv.nomercy.player.core.device.VideoDecoderHost

private val UNTOLD: HostAnswer<Nothing> = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

private val NONE: HostAnswer<List<Nothing>> = HostAnswer.Known(emptyList(), Proof.Asked("decoders", "none"))

/** Answers nothing, except: nothing passes to its output untouched, and it misses the codecs it is told to. */
public class FakeDeviceHost(
	override val name: String = "fake-device",
	private val missingVideo: Set<VideoCodec> = emptySet(),
	private val missingSound: Set<SoundCodec> = emptySet(),
) : DeviceHost {
	override val needsDecoderChip: Boolean = false

	override val videoDecoders: VideoDecoderHost =
		object : VideoDecoderHost {
			override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> =
				if (codec in missingVideo) NONE else UNTOLD
		}

	override val soundDecoders: SoundDecoderHost =
		object : SoundDecoderHost {
			override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> =
				if (codec in missingSound) NONE else UNTOLD
		}

	override fun containers(): HostAnswer<List<SourceContainer>> = UNTOLD

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> = UNTOLD

	override fun screen(): ScreenFacts = ScreenFacts(ranges = UNTOLD, mapsRange = UNTOLD)

	override fun soundOutput(): SoundOutputFacts =
		SoundOutputFacts(
			type = SoundOutputType.UNKNOWN,
			passthrough = NONE,
			maxChannels = UNTOLD,
			sampleRatesHz = UNTOLD,
			bitPerfectRatesHz = UNTOLD,
			mixerRateHz = UNTOLD,
		)

	override fun strains(): Set<DeviceStrain> = emptySet()

	override fun restrictions(): List<Restriction> = emptyList()

	override fun changes(): Flow<Unit> = emptyFlow()
}
