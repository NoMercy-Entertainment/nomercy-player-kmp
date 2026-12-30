// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.keepalive

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

public open class KeepAliveGate(
	private val tone: KeepAliveTone,
	dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
	private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)

	private val userEnabledFlow = MutableStateFlow(false)
	private val foregroundedFlow = MutableStateFlow(false)
	private val otherPlaybackFlow = MutableStateFlow(false)
	private val localPlaybackFlow = MutableStateFlow(false)

	private val activeMutable = MutableStateFlow(false)
	public val active: StateFlow<Boolean> = activeMutable.asStateFlow()

	private var idleJob: Job? = null
	private var conditionJob: Job? = null
	private var playbackJob: Job? = null

	init {
		conditionJob =
			scope.launch {
				combine(
					userEnabledFlow,
					foregroundedFlow,
					otherPlaybackFlow,
					localPlaybackFlow,
				) { userOn, foregrounded, otherPlayback, localPlayback ->
					userOn && foregrounded && !otherPlayback && !localPlayback
				}.collect { shouldIdle -> onIdleConditionChanged(shouldIdle) }
			}
	}

	public fun attachPlayback(
		isPlaying: StateFlow<Boolean>,
		isActiveDevice: StateFlow<Boolean>,
	) {
		playbackJob?.cancel()
		playbackJob =
			scope.launch {
				combine(isPlaying, isActiveDevice) { playing, active -> playing && active }
					.collect { locallyAudible -> localPlaybackFlow.value = locallyAudible }
			}
	}

	public fun setOtherPlayback(playing: Boolean) {
		otherPlaybackFlow.value = playing
	}

	public fun setUserEnabled(enabled: Boolean) {
		userEnabledFlow.value = enabled
	}

	public fun setForegrounded(foregrounded: Boolean) {
		foregroundedFlow.value = foregrounded
	}

	private fun onIdleConditionChanged(conditionsMet: Boolean) {
		if (!conditionsMet) {
			idleJob?.cancel()
			idleJob = null
			deactivate()
			return
		}
		if (idleJob?.isActive != true) {
			idleJob =
				scope.launch {
					delay(IDLE_THRESHOLD_MS)
					activate()
				}
		}
	}

	private fun activate() {
		if (activeMutable.value) return
		activeMutable.value = true
		tone.start()
	}

	private fun deactivate() {
		if (!activeMutable.value && !tone.isRunning) return
		activeMutable.value = false
		tone.stop()
	}

	public fun dispose() {
		conditionJob?.cancel()
		playbackJob?.cancel()
		idleJob?.cancel()
		tone.stop()

		scope.cancel()
	}

	public companion object {
		public const val IDLE_THRESHOLD_MS: Long = 30_000L
	}
}
