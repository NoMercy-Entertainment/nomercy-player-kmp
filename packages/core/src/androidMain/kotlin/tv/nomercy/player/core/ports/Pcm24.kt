// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val PCM_24_BYTES = 3

/** Two to the power 23. A float has 24 bits for the value, so every 24-bit sample fits exactly. */
private const val PCM_24_SCALE = 8_388_608f
private const val PCM_24_MAX = 8_388_607f
private const val BITS_PER_BYTE = 8

/** The 24-bit samples these floats came from. Leaves the position of the floats alone. */
internal fun ByteBuffer.floatsToPcm24(): ByteBuffer {
	val samples: ByteBuffer =
		ByteBuffer.allocateDirect(remaining() / Float.SIZE_BYTES * PCM_24_BYTES).order(ByteOrder.LITTLE_ENDIAN)
	for (index in position() until limit() step Float.SIZE_BYTES) {
		val sample: Int = Math.rint(scaledAt(index).toDouble()).toInt()
		repeat(PCM_24_BYTES) { byte -> samples.put((sample shr byte * BITS_PER_BYTE).toByte()) }
	}
	samples.flip()
	return samples
}

/** Whether each of these floats is a 24-bit sample, and not a value that was changed on the way. */
internal fun ByteBuffer.holdsPcm24(): Boolean =
	(position() until limit() step Float.SIZE_BYTES).all { index ->
		val scaled: Float = scaledAt(index)
		scaled == Math.rint(scaled.toDouble()).toFloat() && scaled == getFloat(index) * PCM_24_SCALE
	}

private fun ByteBuffer.scaledAt(index: Int): Float =
	(getFloat(index) * PCM_24_SCALE).coerceIn(-PCM_24_SCALE, PCM_24_MAX)
