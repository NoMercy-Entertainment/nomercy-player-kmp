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

import tv.nomercy.player.core.player.NetworkState
import tv.nomercy.player.core.player.VisibilityState
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.Platform

internal interface EnvironmentMethods {
	/** Whether the device is online. */
	fun networkState(): NetworkState

	/** What the engine that plays the stream is doing. */
	fun streamState(): BackendState

	/** Whether the viewer can see the player. */
	fun visibilityState(): VisibilityState

	/** The platform the player runs on. */
	fun platform(): Platform
}

internal interface ActivityMethods {
	/** Count this moment as input from the viewer. */
	fun bumpActivity()

	/** Whether the player raises the activity event itself; with a value, change that. */
	fun activityTracking(): Boolean

	fun activityTracking(enabled: Boolean)
}

/** The surroundings of the player and the input of the viewer. */
internal interface ViewMethods :
	EnvironmentMethods,
	ActivityMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class ViewMethodsProof(
	private val player: ComposedPlayer,
) : ViewMethods {
	override fun networkState(): NetworkState = player.networkState()

	override fun streamState(): BackendState = player.streamState()

	override fun visibilityState(): VisibilityState = player.visibilityState()

	override fun platform(): Platform = player.platform()

	override fun bumpActivity(): Unit = player.bumpActivity()

	override fun activityTracking(): Boolean = player.activityTracking()

	override fun activityTracking(enabled: Boolean): Unit = player.activityTracking(enabled)
}
