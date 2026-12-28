// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.flow.Flow

/** What an iPhone, iPad or Apple TV answers about itself. */
internal class AppleDeviceHost(
	private val system: AppleSystem = AppleSystemCalls,
) : DeviceHost,
	ContainerHost by AppleContainers(system) {
	override val name: String get() = system.identity()

	override val needsDecoderChip: Boolean = true

	override val videoDecoders: VideoDecoderHost = AppleVideoDecoders(system)

	override val soundDecoders: SoundDecoderHost = AppleSoundDecoders(system)

	override fun screen(): ScreenFacts = appleScreen(system.isEligibleForHdr())

	override fun soundOutput(): SoundOutputFacts = appleSoundOutput(system.soundRoute())

	override fun outputNames(): OutputNames = OutputNames(sound = system.soundRoute().name)

	override fun strains(): Set<DeviceStrain> =
		setOfNotNull(
			DeviceStrain.HEAT.takeIf { system.isHot() },
			DeviceStrain.POWER.takeIf { system.isSavingPower() },
		)

	override fun restrictions(): List<Restriction> = emptyList()

	override fun changes(): Flow<Unit> = appleDeviceChanges()
}

// One yes or no covers these three; a yes to HDR10+ is not part of it, so that falls to its HDR10 base.
private val ELIGIBLE_RANGES: Set<VideoRange> = setOf(VideoRange.HDR10, VideoRange.HLG, VideoRange.DOLBY_VISION)

private fun appleScreen(isEligible: Boolean): ScreenFacts {
	val asked = Proof.Asked("AVPlayer.eligibleForHDRPlayback", "$isEligible")
	return ScreenFacts(
		ranges = HostAnswer.Known(if (isEligible) ELIGIBLE_RANGES else emptySet(), asked),
		// AVPlayer itself brings an HDR picture down for a screen that cannot show it.
		mapsRange = HostAnswer.Known(true, Proof.Asked("AVPlayer", "maps the range")),
	)
}
