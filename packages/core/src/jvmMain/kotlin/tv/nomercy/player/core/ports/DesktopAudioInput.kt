// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

internal class DesktopAudioInput : AudioInputRouter {
	private val format = AudioFormat(INPUT_RATE.toFloat(), Short.SIZE_BITS, 1, true, false)
	private val input = DataLine.Info(TargetDataLine::class.java, format)

	private fun devices() =
		AudioSystem
			.getMixerInfo()
			.filter { AudioSystem.getMixer(it).isLineSupported(input) }
			.associateBy { it.toString() }

	override fun audioInputs(): Map<String, String> = devices().mapValues { it.value.name }

	override fun inputPermissionGranted(): Boolean? = null

	override fun captureAudio(id: String): Flow<ShortArray> =
		flow {
			val device = devices()[id] ?: throw captureFailure("input-gone")
			try {
				AudioSystem.getTargetDataLine(format, device).use { line ->
					line.open(format)
					line.start()
					val block = ByteBuffer.allocate(INPUT_FRAMES * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
					while (currentCoroutineContext().isActive) {
						val count = line.read(block.array(), 0, block.capacity())
						if (count <= 0) throw captureFailure("input-read-failed")
						emit(ShortArray(count / Short.SIZE_BYTES).also { block.asShortBuffer().get(it) })
					}
				}
			} catch (denied: SecurityException) {
				throw captureFailure("permission-denied", denied)
			} catch (busy: LineUnavailableException) {
				throw captureFailure("input-unavailable", busy)
			}
		}.flowOn(Dispatchers.IO)
}
