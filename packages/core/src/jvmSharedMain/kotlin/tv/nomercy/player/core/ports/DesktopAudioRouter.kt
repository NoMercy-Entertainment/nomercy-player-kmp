// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.UnaskedDeviceHost

internal const val OUTPUT_POLL_MS = 3_000L
private const val AUTOMATIC = "auto"
private const val DEVICE = "audio-device"
private const val DEVICES = "audio-device-list"

internal class DesktopOutputs(
	private val read: (String) -> String?,
) {
	fun snapshot(): List<AudioOutput> {
		val count = read("$DEVICES/count")?.toIntOrNull() ?: return emptyList()
		val selected = read(DEVICE)
		val playing = selected?.takeIf { read("current-ao") != null }
		return (0 until count).mapNotNull { index -> output(index, selected, playing) }
	}

	private fun output(
		index: Int,
		selected: String?,
		playing: String?,
	): AudioOutput? {
		val id = read("$DEVICES/$index/name")?.takeIf { it.isNotBlank() } ?: return null
		val active = id == playing
		return AudioOutput(
			id = id,
			name = read("$DEVICES/$index/description")?.takeIf { it.isNotBlank() } ?: id,
			isDefault = id == AUTOMATIC,
			isChosen = id == selected && id != AUTOMATIC,
			isInUse = active,
			formats = if (active && id != AUTOMATIC) mix() else null,
		)
	}

	private fun mix() =
		UnaskedDeviceHost.soundOutput().copy(
			mixerRateHz = parameter("samplerate"),
			mixChannels = parameter("channel-count"),
		)

	private fun parameter(name: String): HostAnswer<Int> {
		val property = "audio-out-params/$name"
		val value = read(property)?.toIntOrNull()?.takeIf { it > 0 }
		return if (value == null) {
			HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
		} else {
			HostAnswer.Known(value, Proof.Asked(property, value.toString()))
		}
	}
}

internal class DesktopAudioRouter(
	private val read: (String) -> String?,
	private val write: (String, String) -> Boolean,
) : AudioOutputRouter {
	private val devices = DesktopOutputs(read)

	override suspend fun outputs(): List<AudioOutput> = devices.snapshot()

	override suspend fun current(): AudioOutput? = outputs().firstOrNull { it.isInUse }

	override suspend fun select(id: String): Boolean = choose(id) == AudioOutputResult.ACCEPTED

	override suspend fun choose(id: String): AudioOutputResult =
		when {
			read("$DEVICES/count") == null -> AudioOutputResult.NO_ENGINE
			outputs().none { it.id == id } -> AudioOutputResult.GONE
			write(DEVICE, id) -> AudioOutputResult.ACCEPTED
			else -> AudioOutputResult.NOT_ALLOWED
		}

	override suspend fun useDefault(): AudioOutputResult =
		if (write(DEVICE, AUTOMATIC)) AudioOutputResult.ACCEPTED else AudioOutputResult.NOT_ALLOWED

	override fun changes(): Flow<Unit> =
		flow {
			var seen = outputs()
			while (true) {
				delay(OUTPUT_POLL_MS)
				val now = outputs()
				if (now != seen) emit(Unit)
				seen = now
			}
		}.flowOn(Dispatchers.IO)
}
