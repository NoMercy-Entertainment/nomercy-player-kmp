// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

internal class AndroidAudioInput(
	private val context: Context,
) : AudioInputRouter {
	private fun devices(): List<AudioDeviceInfo> =
		context
			.getSystemService(AudioManager::class.java)
			?.getDevices(AudioManager.GET_DEVICES_INPUTS)
			?.toList()
			.orEmpty()

	override fun audioInputs(): Map<String, String> = devices().associate { it.id.toString() to it.productName.toString() }

	override fun inputPermissionGranted(): Boolean =
		context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

	override fun captureAudio(id: String): Flow<ShortArray> =
		flow {
			val device = devices().firstOrNull { it.id.toString() == id } ?: throw captureFailure("input-gone")
			if (!inputPermissionGranted()) throw captureFailure("permission-denied")
			try {
				val recorder = open(device)
				try {
					while (currentCoroutineContext().isActive) emit(read(recorder, device))
				} finally {
					recorder.release()
				}
			} catch (denied: SecurityException) {
				throw captureFailure("permission-denied", denied)
			}
		}.flowOn(Dispatchers.IO)

	private fun open(device: AudioDeviceInfo): AudioRecord {
		val format =
			AudioFormat
				.Builder()
				.setSampleRate(INPUT_RATE)
				.setChannelMask(AudioFormat.CHANNEL_IN_MONO)
				.setEncoding(AudioFormat.ENCODING_PCM_16BIT)
				.build()
		val recorder =
			AudioRecord
				.Builder()
				.setAudioSource(MediaRecorder.AudioSource.MIC)
				.setAudioFormat(format)
				.build()
		var started = false
		try {
			if (recorder.setPreferredDevice(device)) recorder.startRecording()
			started = recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
			if (!started) throw captureFailure("input-not-started")
			return recorder
		} finally {
			if (!started) recorder.release()
		}
	}

	private fun read(
		recorder: AudioRecord,
		device: AudioDeviceInfo,
	): ShortArray {
		val block = ShortArray(INPUT_FRAMES)
		val count = recorder.read(block, 0, block.size)
		if (count <= 0) throw captureFailure("input-read-failed")
		if (recorder.routedDevice?.id != device.id) throw captureFailure("input-changed")
		return block.copyOf(count)
	}
}
