// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.merge
import tv.nomercy.player.core.ports.AudioOutput
import tv.nomercy.player.core.ports.AudioOutputResult
import tv.nomercy.player.core.ports.AudioOutputRouter

internal class AndroidAudioRouter(
	private val context: Context,
	private val routed: () -> AudioDeviceInfo?,
	private val prefer: suspend (AudioDeviceInfo?) -> AudioOutputResult,
) : AudioOutputRouter {
	private val manager = context.getSystemService(AudioManager::class.java)
	private val moved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

	@Volatile
	var preferred: AudioDeviceInfo? = null
		private set

	fun changed() {
		moved.tryEmit(Unit)
	}

	override fun changes(): Flow<Unit> =
		merge(
			moved,
			callbackFlow {
				val callback =
					object : AudioDeviceCallback() {
						override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
							trySend(Unit)
						}

						override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
							trySend(Unit)
						}
					}
				manager.registerAudioDeviceCallback(callback, null)
				awaitClose { manager.unregisterAudioDeviceCallback(callback) }
			},
		)

	override suspend fun outputs(): List<AudioOutput> {
		val sound = androidDeviceHost(context).currentOutput()
		val playing = routed()?.id
		val default = sound.route.device()?.id
		return sound.route.connectedOutputs().map { device ->
			val active = device.id == playing
			AudioOutput(
				id = device.id.toString(),
				name = device.productName.toString(),
				kind = outputKind(device.type),
				isDefault = device.id == default,
				formats = if (active) sound.facts(device) else device.advertisedFormats(),
				isChosen = device.id == preferred?.id,
				isInUse = active,
			)
		}
	}

	override suspend fun current(): AudioOutput? = outputs().firstOrNull { it.isInUse }

	override suspend fun select(id: String): Boolean = choose(id) == AudioOutputResult.ACCEPTED

	override suspend fun choose(id: String): AudioOutputResult =
		allowed {
			val route = androidDeviceHost(context).currentOutput().route
			val device = route.connectedOutputs().find { it.id.toString() == id }
			if (device == null) AudioOutputResult.GONE else apply(device)
		}

	override suspend fun useDefault(): AudioOutputResult = allowed { apply(null) }

	private suspend fun apply(device: AudioDeviceInfo?): AudioOutputResult {
		val result = prefer(device)
		if (result == AudioOutputResult.ACCEPTED) preferred = device
		return result
	}

	override suspend fun selectAudioOutput(): AudioOutputResult =
		allowed {
			val shown =
				Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
					MediaRouter2.getInstance(context).showSystemOutputSwitcher()
			if (shown) AudioOutputResult.ACCEPTED else AudioOutputResult.NOT_ALLOWED
		}

	private suspend fun allowed(action: suspend () -> AudioOutputResult): AudioOutputResult =
		try {
			action()
		} catch (_: SecurityException) {
			AudioOutputResult.NOT_ALLOWED
		}
}

internal fun formatChoice(
	encoding: Int?,
	formats: IntArray?,
): AudioOutputResult {
	if (encoding == null || formats == null) return AudioOutputResult.ACCEPTED
	if (formats.isEmpty() || encoding in formats) return AudioOutputResult.ACCEPTED
	return if (EncodedSound.entries.any { it.encoding == encoding }) {
		AudioOutputResult.FORMAT_UNSUPPORTED
	} else {
		AudioOutputResult.ACCEPTED
	}
}

private fun AudioDeviceInfo.advertisedFormats(): SoundOutputFacts =
	UnaskedDeviceHost.soundOutput().copy(
		type = outputKind(type),
		maxChannels = answerOf("output channels", channelCounts?.maxOrNull()),
		sampleRatesHz = answerOf("output sample rates", sampleRates?.toSet()?.takeIf { it.isNotEmpty() }),
	)
