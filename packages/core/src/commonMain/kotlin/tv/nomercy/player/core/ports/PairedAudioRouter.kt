// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tv.nomercy.player.core.controllers.warning

/** The roles swap after each fade. Read them at the moment of the request. */
internal class PairedAudioRouter(
	private val primary: () -> AudioOutputRouter,
	private val secondary: () -> AudioOutputRouter?,
) : AudioOutputRouter {
	private val lock = Mutex()
	private var preference: String? = null

	override suspend fun outputs(): List<AudioOutput> = primary().outputs()

	override suspend fun current(): AudioOutput? = primary().current()

	private val active = MutableStateFlow(primary())

	fun swapped() {
		active.value = primary()
	}

	@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
	override fun changes(): Flow<Unit> = active.flatMapLatest { it.changes().onStart { emit(Unit) } }

	override suspend fun selectAudioOutput(): AudioOutputResult = primary().selectAudioOutput()

	override suspend fun select(id: String): Boolean = choose(id) == AudioOutputResult.ACCEPTED

	override suspend fun choose(id: String): AudioOutputResult = route(id)

	override suspend fun useDefault(): AudioOutputResult = route(null)

	private suspend fun route(id: String?): AudioOutputResult =
		lock.withLock {
			val first = primary()
			val next = secondary()
			val result = first.applyChoice(id)
			if (result != AudioOutputResult.ACCEPTED) return result
			val other = next?.applyChoice(id) ?: result
			if (other == AudioOutputResult.ACCEPTED) {
				preference = id
			} else {
				first.applyChoice(preference)
			}
			other
		}

	suspend fun prepareSecondaryOrThrow() {
		val result = prepareSecondary()
		if (result != AudioOutputResult.ACCEPTED) throw result.warning()
	}

	suspend fun prepareSecondary(): AudioOutputResult =
		lock.withLock {
			val id = preference ?: return AudioOutputResult.ACCEPTED
			secondary()?.choose(id) ?: AudioOutputResult.NO_ENGINE
		}

	private suspend fun AudioOutputRouter.applyChoice(id: String?): AudioOutputResult =
		if (id == null) useDefault() else choose(id)
}
