// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Where the sound goes now, as the audio session says it. */
internal data class AppleRoute(
	/** The type of the port. Null: no port. */
	val port: String?,
	val name: String?,
	/** The system turns sound into spatial sound on this port. */
	val isSpatial: Boolean,
	/** Zero: the system names no number. */
	val maxChannels: Int,
	val sampleRateHz: Int,
	/** The channels mixed now. Zero: the system names no number. */
	val mixChannels: Int = 0,
)
