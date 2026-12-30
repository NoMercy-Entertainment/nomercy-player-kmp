// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.OutputNames
import tv.nomercy.player.core.device.SoundOutputFacts
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.player.AudioOutputLoss
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioOutput
import tv.nomercy.player.core.ports.AudioOutputResult
import tv.nomercy.player.core.ports.AudioOutputRouter

internal class OutputChoice(
	private val changed: (String?) -> Unit = {},
) {
	private val lock = Mutex()
	private var playing: AudioOutput? = null
	private var announced: String? = null
	var id: String? = null
		private set

	suspend fun select(
		router: AudioOutputRouter,
		output: String,
	): AudioOutputResult =
		lock.withLock {
			val result = router.choose(output)
			if (result == AudioOutputResult.ACCEPTED) {
				id = output
				update(router.current())
			}
			result
		}

	suspend fun checkLoss(
		router: AudioOutputRouter,
		config: PlayerConfig,
		refreshed: (List<AudioOutput>) -> Unit = {},
		refused: (AudioOutputResult) -> Unit = {},
	): Boolean =
		lock.withLock {
			val chosen = id
			val outputs = router.outputs().toList()
			refreshed(outputs)
			val lost = chosen != null && outputs.none { it.id == chosen }
			if (lost) {
				id = null
				val result = router.useDefault()
				if (result != AudioOutputResult.ACCEPTED) refused(result)
			}
			update(router.current())
			lost && config.audioOutputLoss == AudioOutputLoss.PAUSE
		}

	private fun update(active: AudioOutput?) {
		playing = active
		val deviceId = active?.takeUnless { it.isDefault && !it.isChosen }?.id
		if (deviceId == announced) return
		announced = deviceId
		changed(deviceId)
	}

	fun routed(host: DeviceHost): DeviceHost =
		object : DeviceHost by host {
			override fun soundOutput(): SoundOutputFacts = playing?.formats ?: host.soundOutput()

			override fun outputNames(): OutputNames {
				val names = host.outputNames()
				return playing?.let { names.copy(sound = it.id) } ?: names
			}
		}
}

internal fun AudioOutputResult.warning(picker: Boolean = false): PlayerError {
	val code =
		when (this) {
			AudioOutputResult.ACCEPTED -> error("An accepted route has no warning")
			AudioOutputResult.NOT_ALLOWED ->
				if (picker) "core:policy/audioOutputPickerUnsupported" else "core:policy/setSinkIdUnsupported"
			AudioOutputResult.GONE -> "core:policy/audioOutputGone"
			AudioOutputResult.FORMAT_UNSUPPORTED -> "core:policy/audioOutputFormatUnsupported"
			AudioOutputResult.NO_ENGINE -> CoreErrorCodes.BACKEND_MISSING
		}
	return PlayerError(code, ErrorScope.core(), Severity.WARNING, context = mapOf("outputResult" to name))
}
