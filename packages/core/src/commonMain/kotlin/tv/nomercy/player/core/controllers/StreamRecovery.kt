// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorCode
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.BackendErrorPayload
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.net.HttpStatus
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.Clock
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LiveStreamBackend
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.LostPiece
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.factsContext
import tv.nomercy.player.core.ports.streamError
import kotlin.math.roundToLong

// What a player does about a failure before it gives up on the item.
//
// The web's `_attachHlsErrorHandler` has this decision tree and this port had
// none of it: every engine failure went straight out as fatal, so a dropped
// packet on a phone that walked past a wall ended the film, and the viewer got
// an error card for something the browser would have swallowed in a second.
//
// The schedule is the whole contribution. Reloading a source is something any
// engine can do; knowing to reload it three times with a widening gap, to treat
// a second decode failure inside five seconds as the real answer, and to forget
// the count once frames are flowing again, is the part that was written down
// once on the web and nowhere here.
public enum class FailureKind {
	// The connection, not the file: a fragment that did not arrive, a manifest
	// that timed out. Worth retrying, because the thing that broke is outside.
	NETWORK,

	// The bytes. A decoder that refused a format, a track that would not
	// initialise. Worth exactly one attempt — a flush and a reload fixes a
	// corrupt buffer and does nothing at all for a stream this device cannot
	// decode, and the difference shows within seconds.
	MEDIA,

	// Everything else fatal. One reload from the current position, then out.
	OTHER,
}

public enum class RecoveryStep {
	// Load it again from where it stopped.
	RELOAD,

	// Out of attempts. The failure is the answer.
	ESCALATE,
}

// Deliberately not a coroutine, a clock or an event emitter: it decides, and the
// bridge that owns those does the deciding's consequences. That is what makes it
// testable without an engine, which is the reason none of this was caught.
public class StreamRecovery(
	private val maxNetworkRetries: Int = MAX_NETWORK_RETRIES,
) {
	private var networkRetries: Int = 0

	// Its own flag rather than a zero timestamp. A monotonic clock starts at
	// zero, so "attempted at 0" and "never attempted" were the same value and the
	// very first decode failure of a run got two attempts instead of one — which
	// is exactly the moment the policy matters most.
	private var mediaAttempted: Boolean = false
	private var mediaAttemptAtMs: Long = 0L

	// The step to take, and the counters move with it — asking twice is two
	// attempts, which is what a caller that asks and then acts means.
	public fun stepFor(
		kind: FailureKind,
		nowMs: Long,
	): RecoveryStep =
		when (kind) {
			FailureKind.NETWORK -> networkStep()
			else -> singleAttemptStep(nowMs)
		}

	private fun networkStep(): RecoveryStep {
		if (networkRetries >= maxNetworkRetries) return RecoveryStep.ESCALATE

		networkRetries += 1
		return RecoveryStep.RELOAD
	}

	// A second one inside the window means the reload did not take. The window
	// rather than a count, because a decode failure an hour later is a different
	// failure and deserves its own attempt.
	//
	// Shared by MEDIA and OTHER because their answer is the same one — try once,
	// believe the repeat. Naming them separately still earns its keep at the call
	// site, where a caller reading NETWORK against MEDIA is reading the actual
	// distinction the schedule turns on.
	private fun singleAttemptStep(nowMs: Long): RecoveryStep {
		if (mediaAttempted && (nowMs - mediaAttemptAtMs) < MEDIA_WINDOW_MS) return RecoveryStep.ESCALATE

		mediaAttempted = true
		mediaAttemptAtMs = nowMs
		return RecoveryStep.RELOAD
	}

	// One second, then two, then four. How long to wait before the attempt the
	// step above just granted.
	public fun retryDelayMs(kind: FailureKind): Long =
		when (kind) {
			FailureKind.NETWORK -> FIRST_RETRY_DELAY_MS shl (networkRetries - 1).coerceAtLeast(0)
			else -> 0L
		}

	// Frames are flowing, so whatever went wrong is over. Without this a film
	// watched through three bad patches over two hours would exhaust its budget
	// on the third and end, having recovered perfectly from the first two.
	public fun progressed() {
		networkRetries = 0
	}

	// A different item is a different stream, and nothing it inherits from the
	// last one is true of it.
	public fun reset() {
		networkRetries = 0
		mediaAttempted = false
		mediaAttemptAtMs = 0L
	}

	public companion object {
		public const val MAX_NETWORK_RETRIES: Int = 3
		public const val FIRST_RETRY_DELAY_MS: Long = 1_000L
		public const val MEDIA_WINDOW_MS: Long = 5_000L
	}
}

// The policy above, with the things it needs to act: a scope to wait on, a clock
// to measure the window with, and the player whose item is reloaded.
//
// Separate from the bridge because the bridge is already the widest class here —
// it is the translation of an entire engine vocabulary — and recovery is a
// second job with its own state. Given no scope it declines every time, which is
// what a fixture building a bare bridge gets and is the behaviour every platform
// had before this existed.
internal class FailureRecovery(
	private val ctx: PlayerContext,
	private val scope: CoroutineScope?,
	private val clock: Clock,
	private val policy: StreamRecovery = StreamRecovery(),
) {
	private var pending: Job? = null
	private var pendingJump: Job? = null

	init {
		ctx.on(CoreEvents.Seek) { pendingJump?.cancel() }
	}

	// Whether the failure was taken over, so the caller knows not to also report
	// it as the end of the item.
	//
	// Reloading at the position it died on is the one move every engine can make.
	// hls.js has three finer ones — resume the loader, flush and re-append,
	// destroy and rebuild — and which applies is an hls.js detail; what survives
	// the port is the schedule and the giving up, and neither existed here.
	fun tryRecover(
		engineWord: String?,
		failure: EngineFailure? = null,
	): Boolean {
		val item: PlaylistItem = reloadTarget() ?: return false

		// Asked SECOND, because asking spends an attempt. Ahead of the target it
		// would burn the budget on a player with nothing queued and have none
		// left for the item that eventually is.
		if (!worthRetrying(engineWord, item)) return false

		// Read BEFORE the reload, which resets the engine's clock. Without this a
		// recovered stream restarts the film, which is worse than the error card
		// it replaced.
		val resumeAtMs: Long = ctx.placeMs()

		// Non-fatal, the contract's word for "something went wrong and the stream
		// is not dead". A chrome can say so; one that says nothing shows the
		// spinner it was already showing, which is also honest.
		ctx.emit(CoreEvents.StreamError, streamError(engineWord ?: "", false, failure))

		val wait: Long = policy.retryDelayMs(failureKindOf(engineWord))

		scheduleReload(item, resumeAtMs, wait)

		return true
	}

	// Without a scope there is nowhere to schedule a retry.
	private fun reloadTarget(): PlaylistItem? = if (scope == null) null else ctx.playbackItem

	// Frames are flowing again, so the retries that got here are spent budget
	// rather than a running total.
	fun progressed() {
		policy.progressed()
		// Some engines signal readiness inside load, before the new title is mounted.
		if (!ctx.loadTurn.isLocked) ctx.playedItemId = reloadTarget()?.id
	}

	private var signInTries = 0
	private var firstRefusalMs = 0L
	private var lastRefusalMs = 0L
	private val damage = DamageSkips()
	private val samePlace = SamePlaceReloads()
	private val missing = MissingPieces()
	val tail = ctx.missingTail

	/** True when the player can step over the piece or finish at its boundary. */
	fun skipPiece(failure: EngineFailure): Boolean {
		val piece: LostPiece? = failure.lostPiece
		val item: PlaylistItem? = reloadTarget()
		if (piece == null || item == null) return false
		if (tail.includes(piece)) return true
		val engine = ctx.backend
		val duration: Double = engine?.duration() ?: 0.0
		val next: Double? = missing.next(item.id, piece, duration, ctx.recoveryLimits())
		ctx.emit(CoreEvents.Warning, pieceWarning(failure, piece, next))
		if (next == null) {
			val now = engine?.currentTime() ?: 0.0
			val buffered = engine?.buffered() ?: now
			val from = if (buffered > now) minOf(piece.startSeconds, buffered) else now
			tail.remember(LostPiece(from, maxOf(from, piece.endSeconds)))
		} else {
			scheduleJump(item, next)
		}
		return true
	}

	/** True: a reload is on its way, so the failure is not announced. */
	fun takeOver(
		failure: EngineFailure?,
		engineWord: String?,
	): Boolean =
		when {
			failure != null && isExpiredSignIn(failure) -> renewSignIn()
			failure != null && isDamagedFile(failure, playedItem, ctx.backend?.duration()) -> skipDamage(failure)
			failure?.isFinal == true -> false
			failure?.httpStatus == HttpStatus.INTERNAL_SERVER_ERROR -> false
			failure?.httpStatus == HttpStatus.NOT_FOUND && !hasPlayed -> false
			else -> tryRecover(engineWord, failure)
		}

	private val playedItem: PlaylistItem? get() = reloadTarget()?.takeIf { it.id == ctx.playedItemId }

	val hasPlayed: Boolean get() = playedItem != null

	private fun isExpiredSignIn(failure: EngineFailure): Boolean =
		failure.httpStatus == HTTP_UNAUTHORIZED && ctx.authRefresher != null && hasPlayed

	/** False: no jump is left, so the error ends the item. */
	private fun skipDamage(failure: EngineFailure): Boolean {
		val item: PlaylistItem? = playedItem
		val backend: MediaBackend? = ctx.backend
		if (item == null || backend == null) return false
		val at: Double = backend.currentTime()
		val next: Double = damage.next(item.id, at, backend.duration(), ctx.recoveryLimits()) ?: return false
		ctx.emit(CoreEvents.Warning, skipWarning(failure, at, next))
		scheduleJump(item, next)
		return true
	}

	private fun scheduleJump(
		item: PlaylistItem,
		next: Double,
	) {
		scheduleReload(item, (next * MS_PER_SECOND).roundToLong(), 0L)
		pendingJump = pending
	}

	// A load that works again does not give the tries back, a long time without a refusal does.

	/** A sign-in that ran out halfway is renewed and the source loaded again, for a known time. */
	private fun renewSignIn(): Boolean {
		val seconds: Int = ctx.recoveryLimits().signInSeconds
		val now: Long = clock.now()
		if (now - lastRefusalMs > seconds * MS_PER_SECOND) signInTries = 0
		if (signInTries == 0) firstRefusalMs = now
		lastRefusalMs = now
		val item: PlaylistItem? = playedItem
		val renew: (suspend () -> Boolean)? = ctx.authRefresher
		if (item == null || renew == null) return false
		val wait: Long = if (signInTries == 0) 0L else SIGN_IN_RETRY_SECONDS * MS_PER_SECOND.toLong()
		// The loads between the refusals take time too, so the clock decides beside the count.
		val isOutOfTime: Boolean = now + wait - firstRefusalMs > seconds * MS_PER_SECOND
		if (isOutOfTime || signInTries >= seconds / SIGN_IN_RETRY_SECONDS) return false

		signInTries += 1
		scheduleReload(item, ctx.placeMs(), wait) { renew() }
		return true
	}

	// A failed engine can already report zero. Keep the last position the viewer saw.
	fun networkRestored() {
		if (!ctx.loadFailed || !ctx.canResume) return
		policy.progressed()
		val item: PlaylistItem = reloadTarget() ?: return
		val resumeAtMs = (ctx.internalCurrentTime * MS_PER_SECOND).toLong().coerceAtLeast(0L)
		scheduleReload(item, resumeAtMs, 0L, restored = true)
	}

	// One reload waits at a time. It is dropped when the viewer loaded, skipped
	// to another item or stopped meanwhile, and a failed one is reported like
	// any other engine failure instead of escaping into the scope.
	private fun scheduleReload(
		item: PlaylistItem,
		resumeAtMs: Long,
		wait: Long,
		restored: Boolean = false,
		before: suspend () -> Unit = {},
	) {
		pending?.cancel()
		val loadsAtSchedule: Int = ctx.loadsRequested
		val previousSeek = ctx.seekPosition.latest
		pending =
			scope?.launch {
				if (wait > 0L) delay(wait)
				before()
				if (stillWanted(item, loadsAtSchedule, restored)) {
					val sought = ctx.seekPosition.latest?.takeUnless { it === previousSeek }
					val position = sought?.let { (it.seconds * MS_PER_SECOND).roundToLong() } ?: resumeAtMs
					reload(item, position, restored)
				}
			}
	}

	private fun stillWanted(
		item: PlaylistItem,
		loadsAtSchedule: Int,
		restored: Boolean,
	): Boolean {
		if (ctx.loadFailed != restored) return false
		if (restored && !ctx.canResume) return false
		return ctx.loadsRequested == loadsAtSchedule &&
			ctx.playState != PlayState.STOPPED &&
			reloadTarget()?.id == item.id
	}

	private suspend fun reload(
		item: PlaylistItem,
		resumeAtMs: Long,
		restored: Boolean,
	) {
		// Read before the load: an engine that loads stops first and says so.
		val shouldPlay: Boolean = restored || ctx.playState == PlayState.PLAYING
		try {
			val start = if ((ctx.backend as? LiveStreamBackend)?.isLive() == true) 0L else resumeAtMs
			ctx.loadAgain(item, LoadOptions(startPositionMs = start, autoplay = shouldPlay), LoadKind.SAME_SOURCE)
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			ctx.announceReloadFailure(cause)
		}
	}

	// A word that parses as one of our own codes is a DECISION, not a hiccup: the
	// HDR refusal exists to stop playback and explain itself, and reloading the
	// item would put the viewer through the same refusal twice before showing it.
	// The engines' own failures are the ones with no code in this scheme, which is
	// the same test the announcement makes to decide what to call them.
	private fun worthRetrying(
		engineWord: String?,
		item: PlaylistItem,
	): Boolean {
		if (engineWord != null && ErrorCode.parseOrNull(engineWord) != null) return false

		val kind: FailureKind = failureKindOf(engineWord)
		// The connection has its own count; the place counts for the bytes and the decoder.
		if (policy.stepFor(kind, clock.now()) != RecoveryStep.RELOAD) return false
		return kind == FailureKind.NETWORK ||
			samePlace.allows(item.id, ctx.backend?.currentTime() ?: 0.0, ctx.loadsRequested, ctx.recoveryLimits())
	}
}

private fun PlayerContext.placeMs(): Long = ((backend?.currentTime() ?: 0.0) * MS_PER_SECOND).toLong().coerceAtLeast(0L)

private const val MS_PER_SECOND = 1_000.0
private const val HTTP_UNAUTHORIZED = 401
private const val SIGN_IN_RETRY_SECONDS = 5

// A playlist has its own pieces to step over; this is for one file that played.
private fun isDamagedFile(
	failure: EngineFailure,
	played: PlaylistItem?,
	duration: Double?,
): Boolean {
	val url: String = played?.url ?: return false
	return failure.reason == ReasonCode.MEASURED_DECODE_ERROR && !isPlaylistUrl(url) && (duration ?: 0.0) > 0.0
}

private fun pieceWarning(
	failure: EngineFailure,
	piece: LostPiece,
	next: Double?,
): PlayerErrorEvent =
	PlayerErrorEvent(
		code = CoreErrorCodes.MEDIA_ABSENT,
		message = "Missing piece at ${piece.startSeconds} s." + (next?.let { " Continuing at $it s." } ?: ""),
		severity = Severity.WARNING,
		scope = ErrorScope.core(),
		context = failure.factsContext(),
		reason = ReasonCode.SOURCE_MISSING,
	)

private fun skipWarning(
	failure: EngineFailure,
	at: Double,
	next: Double,
): PlayerErrorEvent =
	PlayerErrorEvent(
		code = CoreErrorCodes.DECODE_SKIP,
		message = "a damaged place at $at s is skipped, and playback goes on at $next s",
		severity = Severity.WARNING,
		scope = ErrorScope.core(),
		context = failure.factsContext(),
		reason = ReasonCode.MEASURED_DECODE_ERROR,
	)

/** Loads the item that plays again, and plays on when [opts] says autoplay. False: a newer load came. */
internal suspend fun PlayerContext.loadAgain(
	item: PlaylistItem,
	opts: LoadOptions,
	kind: LoadKind,
): Boolean {
	val asked = halts
	val returning = loadFailed && canResume && opts.autoplay
	// A restored line needs permission from Connect before the engine starts.
	val load = if (returning) opts.copy(autoplay = false) else opts
	val isLoaded: Boolean = loadSource(item, load, kind, playWhenReady = opts.autoplay)
	val isStillWanted: Boolean = opts.autoplay && asked == halts
	if (isLoaded && isStillWanted) {
		if (returning) {
			resumePlayback()
		} else if (phase != PlayerPhase.PAUSED) {
			backend?.play()
		}
	}
	return isLoaded
}

private fun PlayerContext.announceReloadFailure(cause: Throwable) {
	val kind: String = backend?.let { it::class.simpleName } ?: "unknown"
	val code: String = (cause as? PlayerError)?.code ?: CoreErrorCodes.LOAD_FAILED
	emit(CoreEvents.BackendError, BackendErrorPayload(error = cause.message, kind = kind))
	if (loadFailed) return
	emit(
		CoreEvents.Error,
		PlayerErrorEvent(
			code = code,
			message = cause.message ?: "the reload after a stream failure did not load",
			severity = Severity.ERROR,
			scope = ErrorScope.backend(kind),
			// What the failure already knew, and the type that was thrown: the message alone drops both.
			context =
				(cause as? PlayerError)?.context.orEmpty() +
					mapOf("engine" to kind, "thrown" to cause::class.simpleName),
		),
	)
}

// Which of the three a reported failure is.
//
// The engines each have their own vocabulary — Media3 hands over names like
// ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, libVLC and AVFoundation say something
// else entirely — so this reads the words rather than an enum none of them
// share. An unrecognised failure is OTHER, which gets one attempt: the safe end
// of the wrong guess is trying once more, not refusing to.
public fun failureKindOf(reported: String?): FailureKind {
	val word: String = reported?.uppercase() ?: return FailureKind.OTHER

	return when {
		// Asked BEFORE the network words, and that order is the fix.
		//
		// A server that ANSWERED with 404 is not a connection that dropped, but
		// Media3 spells it ERROR_CODE_IO_BAD_HTTP_STATUS — which contains both
		// "_IO_" and "HTTP", so it was read as a transient network failure and
		// reloaded five times against a server that will keep saying 404. That
		// is the reported defect where a server restart locks the video with a
		// 404 and it no longer reaches the offline screen: the budget is spent silently on a
		// permanent failure, and the escalation that would show the offline
		// screen arrives a minute late or not at all.
		//
		// A refused status gets the OTHER treatment — one reload from the
		// current position, then out — because a library that moved while the
		// player was paused is worth exactly one attempt and no more.
		REFUSED_WORDS.any { it in word } -> FailureKind.OTHER
		NETWORK_WORDS.any { it in word } -> FailureKind.NETWORK
		MEDIA_WORDS.any { it in word } -> FailureKind.MEDIA
		else -> FailureKind.OTHER
	}
}

// The server answered and said no. Not a connection problem, whatever the
// engine's constant happens to be spelled like.
private val REFUSED_WORDS: List<String> =
	listOf(
		"BAD_HTTP",
		"HTTP_STATUS",
		"NOT_FOUND",
		"404",
		"403",
		"410",
	)

private val NETWORK_WORDS: List<String> =
	listOf(
		"_IO_",
		"NETWORK",
		"TIMEOUT",
		"CONNECTION",
		"HTTP",
		"UNREACHABLE",
	)

private val MEDIA_WORDS: List<String> =
	listOf(
		"DECOD",
		"DECRYPT",
		"PARSING",
		"MALFORMED",
		"AUDIO_TRACK",
		"CODEC",
		"FORMAT",
	)
