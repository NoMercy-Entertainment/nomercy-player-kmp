// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceKind
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.errors.mediaFormatError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent

/** The next item does not wait longer than this for the server to let go of the last one. */
private const val RELEASE_TIMEOUT_MS = 5_000L

/** One call of the player to load an item. */
internal data class LoadTurn(
	/** The value of [PlayerContext.loadsRequested] that this load has. */
	val number: Int,
	/** The same source again after a lost connection. */
	val isReload: Boolean = false,
)

/** Joins the offer of the item that plays to the engine and to the events of the player. */
internal class OfferedSources(
	private val ctx: PlayerContext,
	private val requester: () -> SourceRequester?,
	/** Returns when what earlier sessions measured is read. */
	private val awaitMemory: suspend () -> Unit,
	private val deviceFor: (soundLanguage: String?) -> OfferDevice,
) {
	private var offered: SourceOffer? = null
	private var session: OfferSession? = null
	private var start: SourceStart? = null

	/** A newer load comes: nobody waits for the open request. */
	fun stopAsking() {
		session?.targets?.stopAsking()
	}

	/** Null: a newer load came. A reload asks the server nothing. */
	suspend fun startOf(
		offer: SourceOffer,
		atSeconds: Double,
		soundLanguage: String?,
		turn: LoadTurn,
	): SourceStart? {
		val playing: SourceStart? = start.takeIf { turn.isReload && offered == offer }
		if (playing != null) return playing.copy(atSeconds = atSeconds)
		leaveItem()
		awaitMemory()
		val opened = OfferSession(offer, deviceFor(soundLanguage), requester())
		offered = offer
		session = opened
		val found: SourceStart? = if (isWanted(turn)) opened.openAndTell(atSeconds) else null
		if (session !== opened || !isWanted(turn)) {
			release(opened)
			return null
		}
		start = found ?: throw nothingLeft(offer, opened)
		return found
	}

	/** The version a later load will most likely choose. Null: a server has to make the source first. */
	fun versionOf(
		offer: SourceOffer,
		atSeconds: Double,
		soundLanguage: String?,
	): SourceStart? = OfferSession(offer, deviceFor(soundLanguage), requester()).versionFor(atSeconds)

	/** The engine holds the source. An engine that watches its own playback tells this itself. */
	fun loaded() {
		val playing: SourceStart = start ?: return
		if (ctx.backend?.reportsSources == true) return
		val kind: SourceKind = if (playing.source is RequestableSource) SourceKind.TARGET else SourceKind.VERSION
		val id: String = playing.source.id
		val verdicts = session?.verdicts()?.get(id).orEmpty()
		ctx.emit(SourceEvents.Chosen, SourceChosen(id, kind, verdicts, playing.atSeconds))
	}

	suspend fun seek(seconds: Double) {
		session?.seek(seconds)
	}

	/** Another item loads, or nothing plays any more. */
	suspend fun leaveItem() {
		val old: OfferSession = session ?: return
		old.targets.stopAsking()
		offered = null
		session = null
		start = null
		// The outgoing item would ask for pieces that are gone.
		if (old.targets.isHeld) ctx.backend?.stop()
		release(old)
	}

	private suspend fun OfferSession.openAndTell(atSeconds: Double): SourceStart? {
		refused().forEach { refusal -> ctx.emit(SourceEvents.Refused, refusal) }
		return open(atSeconds)
	}

	private fun isWanted(turn: LoadTurn): Boolean = ctx.loadsRequested == turn.number

	private suspend fun release(left: OfferSession) {
		try {
			withTimeoutOrNull(RELEASE_TIMEOUT_MS) { left.targets.release() }
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			// The app's own code: its failure is reported and never stops the next item.
			ctx.emit(
				CoreEvents.Error,
				PlayerErrorEvent(
					code = CoreErrorCodes.CLEANUP_FAILED,
					message = "The app could not release a source: ${cause.message}",
					severity = Severity.WARNING,
					scope = ErrorScope.core(),
				),
			)
		}
	}

	private fun nothingLeft(
		offer: SourceOffer,
		opened: OfferSession,
	): PlayerError =
		mediaFormatError(
			CoreErrorCodes.NOTHING_LEFT,
			"This device plays no source of the offer.",
			mapOf("id" to offer.id, "reason" to ReasonCode.NOTHING_LEFT.id, "verdicts" to opened.verdicts()),
		)
}
