// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.cast.HandoffResult
import tv.nomercy.player.core.events.CastTarget
import tv.nomercy.player.core.player.CastState
import tv.nomercy.player.core.ports.AudioOutput

internal interface CastHandoffMethods {
	/** Where playback is between this device and another screen. */
	fun castState(): CastState

	fun castState(state: CastState)

	/** Hand playback to another screen or take it back. A browser picks the device itself; a native app names it. */
	suspend fun transferTo(target: CastTarget?): Boolean

	/** Deprecated: use transferTo with an AirPlay target. */
	fun transferToExternal(): HandoffResult
}

internal interface AudioOutputMethods {
	/** The places the sound can go. */
	suspend fun audioOutputs(): List<AudioOutput>

	/** Where the sound goes now; with an id, send it there. */
	suspend fun audioOutput(): AudioOutput?

	suspend fun audioOutput(id: String): Boolean
}

/** Playing on another screen and where the sound goes. */
internal interface CastMethods :
	CastHandoffMethods,
	AudioOutputMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class CastMethodsProof(
	private val player: ComposedPlayer,
) : CastMethods {
	override fun castState(): CastState = player.castState()

	override fun castState(state: CastState): Unit = player.castState(state)

	override suspend fun transferTo(target: CastTarget?): Boolean = player.transferTo(target)

	override fun transferToExternal(): HandoffResult = player.transferToExternal()

	override suspend fun audioOutputs(): List<AudioOutput> = player.audioOutputs()

	override suspend fun audioOutput(): AudioOutput? = player.audioOutput()

	override suspend fun audioOutput(id: String): Boolean = player.audioOutput(id)
}
