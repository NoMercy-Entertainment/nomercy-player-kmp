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

import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlayerErrorEvent

internal interface ErrorWords {
	/** The sentence a viewer reads for an error, a failed item or a warning. */
	fun errorText(
		failure: PlayerErrorEvent,
		deviceLanguage: String?,
	): String

	fun errorText(
		failure: PlayerError,
		deviceLanguage: String?,
	): String

	fun errorText(
		failure: ItemFailed,
		deviceLanguage: String?,
	): String
}

/** What the player says to a viewer when something fails. */
internal interface ErrorMethods : ErrorWords

/** Compiles only while [ComposedPlayer] has every method above. */
internal class ErrorMethodsProof(
	private val player: ComposedPlayer,
) : ErrorMethods {
	override fun errorText(
		failure: PlayerErrorEvent,
		deviceLanguage: String?,
	): String = player.errorText(failure, deviceLanguage)

	override fun errorText(
		failure: PlayerError,
		deviceLanguage: String?,
	): String = player.errorText(failure, deviceLanguage)

	override fun errorText(
		failure: ItemFailed,
		deviceLanguage: String?,
	): String = player.errorText(failure, deviceLanguage)
}
