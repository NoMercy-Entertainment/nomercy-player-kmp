// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** An Apple device that plays the codec strings it is given and nothing else. */
internal class FakeAppleSystem(
	private val codecs: Set<String> = emptySet(),
	private val types: List<String> = emptyList(),
	private val chips: Set<UInt> = emptySet(),
	private val isHdr: Boolean = false,
	private val route: AppleRoute = AppleRoute(null, null, false, 0, 0),
	private val strained: Set<DeviceStrain> = emptySet(),
) : AppleSystem {
	override fun soundRoute(): AppleRoute = route

	override fun isHot(): Boolean = DeviceStrain.HEAT in strained

	override fun isSavingPower(): Boolean = DeviceStrain.POWER in strained

	override fun identity(): String = "a phone, version 1"

	override fun plays(mimeType: String): Boolean =
		mimeType
			.substringAfter("codecs=\"")
			.substringBefore('"')
			.split(", ")
			.all(codecs::contains)

	override fun containerTypes(): List<String> = types

	override fun decodesInHardware(codecType: UInt): Boolean = codecType in chips

	override fun isEligibleForHdr(): Boolean = isHdr
}
