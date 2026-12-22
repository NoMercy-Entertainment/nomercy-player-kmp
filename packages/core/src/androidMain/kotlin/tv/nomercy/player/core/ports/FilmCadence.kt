// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/** Media3 reports frame times in microseconds and swap deadlines in nanoseconds. */
internal object FilmCadence {
	const val US_PER_MS = 1_000L
	const val NS_PER_US = 1_000L
	const val LONG_SLOT_US = 50_000L
	const val MAX_SAMPLE_AGE_US = 100_000L
	private val pictureUs = 41_500L..42_000L
	private val shortUs = 33_000L..34_000L
	private val longUs = 49_500L..51_000L
	private val shortNs = shortUs.first * NS_PER_US..shortUs.last * NS_PER_US
	val longNs = longUs.first * NS_PER_US..longUs.last * NS_PER_US

	fun adjacent(
		previous: Long?,
		next: Long,
	): Boolean = previous != null && next - previous in pictureUs

	fun alternatingUs(
		previous: Long,
		next: Long,
	): Boolean =
		when (previous) {
			in shortUs -> next in longUs
			in longUs -> next in shortUs
			else -> false
		}

	fun alternatingNs(
		previous: Long,
		next: Long,
	): Boolean =
		when (previous) {
			in shortNs -> next in longNs
			in longNs -> next in shortNs
			else -> false
		}

	fun validSpeed(speed: Float): Boolean = speed.isFinite() && speed > 0f
}
