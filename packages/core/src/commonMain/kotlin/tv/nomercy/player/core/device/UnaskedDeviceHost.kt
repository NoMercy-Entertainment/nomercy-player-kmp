// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

private val NO_ANSWER = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

/** Stands in on a platform without a [DeviceHost]: every answer is not known, so nothing is refused. */
internal object UnaskedDeviceHost : DeviceHost {
	override val name: String = "unasked"
	override val needsDecoderChip: Boolean = false

	override val videoDecoders: VideoDecoderHost =
		object : VideoDecoderHost {
			override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> = NO_ANSWER
		}

	override val soundDecoders: SoundDecoderHost =
		object : SoundDecoderHost {
			override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> = NO_ANSWER
		}

	override fun containers(): HostAnswer<List<SourceContainer>> = NO_ANSWER

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> = NO_ANSWER

	override fun screen(): ScreenFacts = ScreenFacts(ranges = NO_ANSWER, mapsRange = NO_ANSWER)

	override fun soundOutput(): SoundOutputFacts =
		SoundOutputFacts(
			type = SoundOutputType.UNKNOWN,
			passthrough = NO_ANSWER,
			maxChannels = NO_ANSWER,
			sampleRatesHz = NO_ANSWER,
			bitPerfectRatesHz = NO_ANSWER,
			mixerRateHz = NO_ANSWER,
		)

	override fun strains(): Set<DeviceStrain> = emptySet()

	override fun restrictions(): List<Restriction> = emptyList()

	override fun changes(): Flow<Unit> = emptyFlow()
}
