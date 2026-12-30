// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceKind
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.errors.mediaFormatError
import tv.nomercy.player.core.errors.partOf
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.LoadOptions

internal val LoadOptions.startSeconds: Double get() = startPositionMs / 1_000.0

/** One call of the player to load an item. */
internal data class LoadTurn(
	/** The value of [PlayerContext.loadsRequested] that this load has. */
	val number: Int,
	val kind: LoadKind,
	val autoplayAt: Int,
)

/** What a load starts. */
internal enum class LoadKind {
	ITEM,

	/** The item that plays, after a lost connection. */
	SAME_SOURCE,

	/** The item that plays, after its source failed. When this one fails too, another one may follow. */
	NEXT_SOURCE,
}

/** The offer of one item, from its load until the next one. */
internal class HeldOffer(
	val item: PlaylistItem,
	val offer: SourceOffer,
	val session: OfferSession,
) {
	/** What the engine holds, or holds next. */
	var start: SourceStart? = null

	/** The id of the source that failed and why, until the next one plays. */
	var left: Pair<String, Verdict>? = null

	/** A source of this item was told as playing. */
	var wasOnScreen: Boolean = false

	/** The failure that already had its one other source. */
	var oneMore: PlayerErrorEvent? = null

	/** What the viewer had, until the next source is ready for it. */
	var viewer: ViewerChoice? = null

	/** Nothing is left, and the viewer was told. */
	var isOver: Boolean = false

	fun fileIdOf(id: String): String? = session.find(id)?.fileId

	fun nothingLeft(): PlayerError {
		val verdicts = session.verdicts
		val reason = session.because
		val sourceId = verdicts.entries.firstOrNull { (_, parts) -> parts.values.any { it.reason == reason } }?.key
		val codec = sourceId?.let { codecOf(it, reason) }
		return mediaFormatError(
			CoreErrorCodes.NOTHING_LEFT,
			"This device plays no source of the offer.",
			buildMap {
				put("id", item.id)
				put("reason", ReasonCode.NOTHING_LEFT.id)
				put("because", reason?.id)
				put("verdicts", verdicts)
				if (codec != null) put("codec", codec)
			},
		)
	}

	private fun codecOf(
		id: String,
		reason: ReasonCode?,
	): String? {
		val source = session.find(id) ?: return null
		return when (reason?.let { partOf(it) }) {
			Part.VIDEO_DECODER -> source.video?.codec?.id
			Part.SOUND_DECODER ->
				source.sound
					.map { it.codec.id }
					.distinct()
					.singleOrNull()
			else -> null
		}
	}
}

/** False: a newer load came. */
private fun PlayerContext.isWanted(turn: LoadTurn): Boolean = loadsRequested == turn.number

/** Joins the offer of the item that plays to the engine and to the events of the player. */
internal class OfferedSources(
	private val ctx: PlayerContext,
	private val requester: () -> SourceRequester?,
	/** Returns when what earlier sessions measured is read. */
	private val awaitMemory: suspend () -> Unit,
	private val deviceFor: (soundLanguage: String?) -> OfferDevice,
	private val scope: CoroutineScope,
) {
	/** Null while an item without an offer plays, or nothing. */
	var held: HeldOffer? = null
		private set

	/** What a second engine opened, until it takes over. */
	private var prepared: HeldOffer? = null

	/** A newer load comes: nobody waits for the open request. */
	fun stopAsking() {
		held?.session?.targets?.stopAsking()
	}

	/** Null: a newer load came. A reload asks the server nothing. */
	suspend fun startOf(
		item: PlaylistItem,
		offer: SourceOffer,
		opts: LoadOptions,
		turn: LoadTurn,
	): SourceStart? {
		val atSeconds: Double = opts.startSeconds
		val soundLanguage: String? = opts.preferredAudioLanguage
		val playing: SourceStart? = held?.takeIf { turn.kind != LoadKind.ITEM && it.offer == offer }?.start
		if (playing != null) return playing.copy(atSeconds = atSeconds)
		leaveItem()
		awaitMemory()
		val opened = HeldOffer(item, offer, sessionOf(offer, soundLanguage))
		held = opened
		val found: SourceStart? = if (ctx.isWanted(turn)) opened.session.openAndTell(atSeconds) else null
		if (held !== opened || !ctx.isWanted(turn)) {
			opened.session.targets.release()
			return null
		}
		opened.start = found ?: throw opened.nothingLeft()
		return found
	}

	/** The version a later load will most likely choose. Null: a server has to make the source first. */
	fun versionOf(
		offer: SourceOffer,
		atSeconds: Double,
		soundLanguage: String?,
	): SourceStart? = sessionOf(offer, soundLanguage).versionFor(atSeconds)

	/** The engine holds the source. An engine that watches its own playback tells this itself. */
	fun loaded() {
		val playing: SourceStart = held?.start ?: return
		if (ctx.backend?.reportsSources == true) return
		val kind: SourceKind = if (playing.source is RequestableSource) SourceKind.TARGET else SourceKind.VERSION
		val id: String = playing.source.id
		val verdicts =
			held
				?.session
				?.verdicts
				?.get(id)
				.orEmpty()
		tell(SourceChosen(id, kind, verdicts, playing.atSeconds))
	}

	/** A source is on screen. After another one of this item with a known fault it is a switch. */
	fun tell(chosen: SourceChosen) {
		val left: Pair<String, Verdict>? = held?.left
		held?.left = null
		held?.wasOnScreen = true
		held?.session?.nowPlaying(chosen.id)
		if (left == null || left.first == chosen.id) {
			return ctx.emit(SourceEvents.Chosen, chosen.copy(fileId = held?.fileIdOf(chosen.id)))
		}
		val move = SourceSwitched(left.first, chosen.id, left.second, chosen.atSeconds)
		ctx.emit(SourceEvents.Switched, move.withDetails(held?.fileIdOf(chosen.id), chosen.verdicts))
		// After the switch is noted, so its answer is still the one of the source left behind.
		ctx.reportLog.nowPlaying(chosen.copy(fileId = held?.fileIdOf(chosen.id)))
	}

	suspend fun seek(seconds: Double) {
		held?.session?.seek(seconds)
	}

	/** Another item loads, or nothing plays any more. */
	suspend fun leaveItem() {
		val old: OfferSession = held?.session ?: return
		old.targets.stopAsking()
		held = null
		// The outgoing item would ask for pieces that are gone.
		if (old.targets.isHeld) ctx.backend?.stop()
		old.targets.release()
	}

	/** The url for a second engine that opens [item] before it plays. Null: a server has to make the source first. */
	fun prepare(
		item: PlaylistItem,
		offer: SourceOffer,
	): String? {
		val session: OfferSession = sessionOf(offer, soundLanguage = null)
		val start: SourceStart? = session.versionFor(atSeconds = 0.0)
		start?.let { session.nowPlaying(it.source.id) }
		prepared = HeldOffer(item, offer, session).also { it.start = start }
		return start?.url
	}

	/** The second engine took over with [item], without a load. */
	fun swappedIn(item: PlaylistItem) {
		val old: OfferSession? = held?.session
		held = prepared?.takeIf { it.item.id == item.id }
		prepared = null
		old?.let { session -> scope.launch { session.targets.release() } }
		loaded()
	}

	/** The offer to go on in after [cause] kept the first source of an item from opening. */
	fun offerAfter(
		cause: Throwable,
		turn: LoadTurn,
	): HeldOffer? {
		val isSameForAll: Boolean = failureKindOf(cause.message) == FailureKind.NETWORK
		return held?.takeIf { turn.kind == LoadKind.ITEM && ctx.isWanted(turn) && !isSameForAll }
	}

	/** Null: a newer load came. */
	suspend fun startAfterFailed(
		opened: HeldOffer,
		turn: LoadTurn,
		atSeconds: Double,
	): SourceStart? {
		val failure = MeasuredFailure(sourceId = "", ReasonCode.UNEXPLAINED_ERROR, atSeconds)
		val next: SourceStart? = opened.after(failure, isNamed = false, ctx)
		if (held !== opened || !ctx.isWanted(turn)) return null
		opened.start = next ?: throw opened.nothingLeft()
		return next
	}

	private suspend fun OfferSession.openAndTell(atSeconds: Double): SourceStart? {
		refused().forEach { refusal -> ctx.emit(SourceEvents.Refused, refusal) }
		return open(atSeconds)
	}

	private fun sessionOf(
		offer: SourceOffer,
		soundLanguage: String?,
	) = OfferSession(offer, deviceFor(soundLanguage), requester(), ::tellReleaseFailed)

	private fun tellReleaseFailed(cause: Throwable) {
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
