// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.queue

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PreventedAction
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.music.MusicEvents
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.NMMusicPlayer.PreparedStart

/** What the plugin is allowed to do at the end of a track. */
public data class AutoAdvanceOptions(
	val enabled: Boolean = true,
	/**
	 * What plays next. Null is the player's own order, which is what the web
	 * means by "no generator" — identical behaviour, one less thing to pass.
	 */
	val generator: PlaylistGenerator? = null,
	/** On `itemEndingSoon`, hand off to `NMMusicPlayer.crossfadeTo`. Default `false`. */
	val crossfade: Boolean = false,
	/** Crossfade duration in seconds. Default `0` — a hard cut. */
	val crossfadeDuration: Double = 0.0,
	/**
	 * On `itemEndingSoon`, warm the coming track through [NMMusicPlayer.preloadNow]
	 * when [crossfade] is off. Crossfading already primes the engine's own
	 * secondary slot — see [onItemEndingSoon] — so this only fires the
	 * separate warm when there is no crossfade doing it already.
	 */
	val preloadNextOnEnding: Boolean = false,
	/** With [crossfade] off, load the coming track early so it starts without a gap. Default `false`. */
	val prepareNext: Boolean = false,
)

/**
 * Moves to the next track when one finishes.
 *
 * The same `auto-advance` id the web plugin has, so a consumer moving code
 * across writes the same line:
 *
 *     player.addPlugin(AutoAdvancePlugin(player))
 *
 * Do NOT register it when something else drives the queue — a Connect session,
 * a cast receiver, a server-driven radio. Two things advancing one queue skip a
 * track each time, and the symptom looks like a corrupt playlist rather than
 * two owners.
 *
 * The generator is the reason this is worth having as a plugin rather than a
 * flag on the player: "what comes after this" is where radio, recommendations
 * and mood ordering live, and a player that hardcoded index + 1 closes all of
 * them off.
 */
@Suppress("TooManyFunctions")
public open class AutoAdvancePlugin(
	private val player: ComposedPlayer,
	opts: AutoAdvanceOptions = AutoAdvanceOptions(),
) : Plugin<AutoAdvanceOptions>() {
	private var opts: AutoAdvanceOptions = opts

	/** Applies new options in place; remove then add leaves an instant with no listener. */
	public fun configure(next: AutoAdvanceOptions) {
		opts = next
		pendingNext = null
		refreshPrepared()
	}

	public companion object Manifest : PluginManifest {
		override val id: String = "auto-advance"

		// Two, matching the web plugin this mirrors.
		override val version: String = "2.0.0"
	}

	override val manifest: PluginManifest get() = Manifest

	override val options: AutoAdvanceOptions get() = opts

	override fun use() {
		on(CoreEvents.Ended) { if (opts.enabled) onEnded() }
		on(CoreEvents.NextPrevented) { logRefusal("next", it) }
		on(CoreEvents.PlayPrevented) { logRefusal("play", it) }
		listenForFade()
		listenForQueueChanges()
		listenForPause()
	}

	private fun logRefusal(
		action: String,
		refusal: PreventedAction,
	) {
		if (refusal.source == autoAdvance.source) {
			logger.warn("Automatic $action refused: ${refusal.reason}")
		}
	}

	override fun dispose() {
		music?.dropPrepared()
	}

	private fun onEnded() {
		when {
			// The fade is already carrying playback to the next track: the end is not a second move.
			fading -> endedDuringFade = true
			// A server frame can start the next track just before this one ends.
			advancing || music?.isStartingPrepared() == true -> Unit
			else -> {
				advancing = true
				val ended = player.item()?.id
				launch { advanceAfterEnd(ended) }
			}
		}
	}

	private suspend fun advanceAfterEnd(ended: String?) {
		try {
			// A track picked as this one ended wins.
			val isPicked = player.item()?.id != ended
			if (!isPicked && !startPrepared()) advance()
			runHandlers { endedHandlers.forEach { h -> h() } }
		} catch (failure: PlayerError) {
			// A next track that cannot load must not escape this launch and crash the host.
			player.item()?.let { player.emit(CoreEvents.ItemFailed, ItemFailed(it, failure)) }
		} finally {
			advancing = false
		}
	}

	// True when the end is answered: the prepared track plays, or a host refused the move.
	private suspend fun startPrepared(): Boolean {
		val music: NMMusicPlayer = music ?: return false
		val waiting: PlaylistItem? = comingTrack()?.takeIf { music.isPrepared(it.id) }
		if (waiting == null || pausedByUser) return false
		if (opts.generator != null || announceNext()) playComingTrack(music)
		return true
	}

	// Asks again what comes: a listener of the announcement may have edited the queue.
	private suspend fun playComingTrack(music: NMMusicPlayer) {
		val next: PlaylistItem = comingTrack() ?: return loadComingTrack(autoplay = true)
		var start = PreparedStart.MISSING
		fading = true
		fadeTo = next.id
		startDropped = false
		try {
			runHandlers {
				// A plugin removal must not leave the audio on one track and the cursor on another.
				withContext(NonCancellable) { start = music.playPrepared(next, targetIndexOf(next), autoAdvance) }
			}
		} finally {
			fading = false
			fadeTo = null
			endedDuringFade = false
		}
		when (start) {
			PreparedStart.MISSING -> player.item(next.id)
			PreparedStart.SUPERSEDED -> answerDroppedStart()
			PreparedStart.STARTED -> Unit
		}
	}

	// A stop, a seek or a pick ended the start and answers the end itself. A pause or an edit does not.
	private suspend fun answerDroppedStart() {
		if (player.item()?.id != armedId) return
		val paused: Boolean = player.playState() == PlayState.PAUSED && !isSounding()
		val edited: Boolean = startDropped && isSounding()
		if (paused || edited) loadComingTrack(autoplay = edited)
	}

	// A track that played out was playing: a pause or a stop by the user leaves the ended phase.
	private fun isSounding(): Boolean = player.playState() == PlayState.PLAYING || player.phase() == PlayerPhase.ENDED

	// For a move that is announced already: next() would announce it twice.
	private suspend fun loadComingTrack(autoplay: Boolean) {
		val repeats: Boolean = player.repeatState() == RepeatState.ONE
		val coming: PlaylistItem? = if (repeats) player.item() else resolveNextCached()
		when {
			coming != null -> player.item(coming.id, autoplay)
			opts.generator == null -> player.emit(CoreEvents.QueueExhausted, Unit)
		}
	}

	// The events of player.next(), for a move that loads nothing.
	private suspend fun announceNext(): Boolean {
		val outcome = player.dispatchBefore(CoreEvents.BeforeNext, autoAdvance)
		if (outcome.prevented) {
			player.emit(CoreEvents.NextPrevented, PreventedAction(outcome.reason, autoAdvance.source))
		} else {
			player.emit(CoreEvents.Next, PlaySource(autoAdvance.source))
		}
		return !outcome.prevented
	}

	// One at a time, and each asks for the latest answer: two loads in one slot can land in either order.
	private suspend fun prepareNext() {
		preparing.withLock { runHandlers { music?.prepareNext(comingTrack()) } }
	}

	private fun prepares(): Boolean = opts.enabled && opts.prepareNext && !opts.crossfade

	private fun refreshPrepared() {
		when {
			!prepares() -> music?.dropPrepared()
			armed -> {
				// The player's own order follows the repeat mode; a generator's pick does not.
				if (opts.generator == null) pendingNext = null
				launch { prepareNext() }
			}
		}
	}

	// An engine that pauses itself at the end of a track is no user who paused.
	private fun listenForPause() {
		on(CoreEvents.Pause) { pausedByUser = it.source != ActionSource.BACKEND_SETTLE }
		on(CoreEvents.Play) { pausedByUser = false }
	}

	private fun listenForFade() {
		// The other half of the dispatch list, and the one that was missing.
		// `itemEndingSoon` has a producer and had no consumer at all, so the
		// hand-off window this plugin exists to use went by untouched: every
		// track change was a hard cut into a load that started at silence.
		on(CoreEvents.ItemEndingSoon) { warning ->
			if (opts.enabled) launch { arm(warning.remaining) }
		}

		// The fade begins when its own length is left, not when the window opens.
		on(CoreEvents.Time) { tick ->
			val fadeIsDue: Boolean = opts.crossfade && tick.duration - tick.time <= opts.crossfadeDuration
			if (armed && fadeIsDue) startFade()
		}

		// Where the fade really goes: a listener may have sent it to another track.
		on(MusicEvents.CrossfadeStart) { if (ownFade) fadeTo = it.to.id }

		// Repeat ONE means this track again: a fade into the next one is the wrong answer.
		on(CoreEvents.Repeat) { change ->
			if (change.state == RepeatState.ONE) dropFade()
			refreshPrepared()
		}
	}

	// Kept when a hub frame already moved the cursor onto the track that is fading in.
	private fun dropFade() {
		if (!prepares()) armed = false
		if (fading && player.item()?.id == armedId) {
			startDropped = true
			music?.cancelCrossfade()
		}
	}

	private fun listenForQueueChanges() {
		// Invalidates the cache below on any item change, not just this
		// plugin's own advance(). A shuffle announces the playing track again.
		on(CoreEvents.Item) { change ->
			pendingNext = null
			if (change.item?.id != armedId) armed = false
		}

		// A load answers a held end, and the track it brings has its own window.
		on(CoreEvents.BeforeLoad) {
			armed = false
			endedDuringFade = false
		}

		// An edit inside the window changes who is next, and may take the fading track away.
		on(CoreEvents.QueueMutated) {
			pendingNext = null
			val target: String? = fadeTo
			if (target != null && player.queue().none { it.id == target }) dropFade()
			refreshPrepared()
		}
	}

	// Null on a player that is no music player: it has no second slot and no fade.
	private val music: NMMusicPlayer? = player as? NMMusicPlayer

	private val autoAdvance = ActionOptions(source = ActionSource.AUTO_ADVANCE)

	private var pausedByUser: Boolean = false
	private var armed: Boolean = false
	private var armedId: String? = null
	private var fadeTo: String? = null
	private val preparing: Mutex = Mutex()

	// True while a fade or the start of the prepared track runs.
	private var fading: Boolean = false
	private var startDropped: Boolean = false
	private var advancing: Boolean = false
	private var endedDuringFade: Boolean = false
	private var ownFade: Boolean = false
	private var fadeTarget: Int = -1

	@Suppress("TooGenericExceptionCaught", "SwallowedException")
	private suspend fun runHandlers(block: suspend () -> Unit) {
		try {
			block()
		} catch (cancel: CancellationException) {
			throw cancel
		} catch (failure: Throwable) {
			// A host hook or a preparation that throws costs itself, not the track change.
			logger.warn("a handler of the track change failed (${failure::class.simpleName})")
		}
	}

	// The window opened: remember it, and start at once when the last seconds are already here.
	private suspend fun arm(remaining: Double) {
		if (!opts.crossfade) {
			onItemEndingSoon()
			return
		}
		runHandlers { preloadHandlers.forEach { h -> h(resolveNextCached()) } }
		armNow()
		if (remaining <= opts.crossfadeDuration) startFade()
	}

	private fun armNow() {
		armed = true
		armedId = player.item()?.id
	}

	private fun startFade() {
		if (fading || !armed) return
		fading = true
		launch { runFade() }
	}

	// A plugin removal must not cut a fade in half: the engine is mid-mix.
	@Suppress("TooGenericExceptionCaught", "SwallowedException")
	private suspend fun runFade() {
		var landed = false
		try {
			withContext(NonCancellable) {
				landed = fadeIntoNext()
			}
		} catch (cancel: CancellationException) {
			throw cancel
		} catch (failure: Throwable) {
			// Missing url, an engine that cannot hold two tracks, a failed load: the end plays as a hard cut.
			logger.warn("the crossfade failed, the end plays as a cut (${failure::class.simpleName})")
			landed = false
		} finally {
			fading = false
			armed = false
			ownFade = false
			fadeTo = null
		}
		val ended: Boolean = endedDuringFade
		endedDuringFade = false
		if (!landed && ended) launch { answerHeldEnd() }
	}

	// The track played out inside a fade that never landed, and nothing was loaded since.
	private suspend fun answerHeldEnd() {
		val playing: Boolean = isSounding()
		val current: PlaylistItem? = player.item()
		val stays: Boolean = current?.id != armedId || player.repeatState() == RepeatState.ONE
		when {
			playing && !stays -> advance()
			playing || player.playState() == PlayState.PAUSED ->
				(if (stays) current else resolveNextCached())?.let { player.item(it.id, autoplay = playing) }
		}
	}

	private suspend fun fadeIntoNext(): Boolean {
		val music: NMMusicPlayer = music ?: return false
		val next: PlaylistItem = comingTrack() ?: return false
		fadeTarget = targetIndexOf(next)
		ownFade = true
		runHandlers { crossfadeHandlers.forEach { h -> h(next, opts.crossfadeDuration) } }
		// On the player, not the plugin: a removed plugin loses its listeners while its fade still lands.
		val landing: Subscription = music.on(MusicEvents.CrossfadeComplete) { adopt(music, it.item) }
		try {
			return music.crossfadeTo(next, opts.crossfadeDuration)
		} finally {
			landing.dispose()
		}
	}

	private fun targetIndexOf(next: PlaylistItem): Int {
		val queue: List<PlaylistItem> = player.queue()
		val after: Int = player.index() + 1
		return if (queue.getOrNull(after)?.id == next.id) after else queue.indexOfFirst { it.id == next.id }
	}

	// By index first, so a queue that holds one track twice lands on the copy that follows.
	private fun adopt(
		music: NMMusicPlayer,
		item: PlaylistItem,
	) = music.adoptCrossfaded(item, fadeTarget)

    /*
     * Warm the next track and, when configured, start the crossfade into it.
     *
     * Public for the same reason [advance] is: a chrome that shows an "up next"
     * card wants the same preparation the timer would have done.
     */

	/**
	 * Load the coming track into the next slot.
	 *
	 * Safe to call at any time and a no-op when the queue has nothing after
	 * this. The reference exposes it so a host can warm the next track on its
	 * own schedule — a radio UI priming as soon as the listener picks a
	 * station, rather than waiting for the ending-soon threshold — and without
	 * it the only way to preload was to sit and wait for the plugin to decide.
	 *
	 * Failures are swallowed, as they are there: a preload that did not land
	 * costs a gapless transition, not the track that is currently playing.
	 */
	@Suppress("TooGenericExceptionCaught", "SwallowedException")
	public suspend fun preloadNext() {
		val next: PlaylistItem = resolveNextCached() ?: return

		try {
			player.preloadNow(next)
		} catch (failure: Throwable) {
			// Swallowed as the reference swallows it: a preload that did not
			// land costs a gapless transition, not the track now playing.
			logger.warn("the next track did not preload (${failure::class.simpleName})")
		}
	}

	/**
	 * Extra work to run when an item ends, after the built-in advance.
	 *
	 * The three handler lists are how the reference lets a host add behaviour
	 * without subclassing — an analytics ping on every advance, a scrobble, a
	 * queue refill. None of them existed here, so the only way to react was to
	 * listen for the event separately and re-derive what the plugin had
	 * already worked out.
	 */
	public fun addEndedHandler(handler: suspend () -> Unit) {
		endedHandlers += handler
	}

	/** Extra work to run when the item is ending soon, given what is next. */
	public fun addPreloadHandler(handler: suspend (PlaylistItem?) -> Unit) {
		preloadHandlers += handler
	}

	/** Extra work to run alongside a crossfade, given what is next and how long. */
	public fun addCrossfadeHandler(handler: suspend (PlaylistItem?, Double) -> Unit) {
		crossfadeHandlers += handler
	}

	private val endedHandlers: MutableList<suspend () -> Unit> = mutableListOf()
	private val preloadHandlers: MutableList<suspend (PlaylistItem?) -> Unit> = mutableListOf()
	private val crossfadeHandlers: MutableList<suspend (PlaylistItem?, Double) -> Unit> = mutableListOf()

	public suspend fun onItemEndingSoon() {
		if (!opts.crossfade) {
			if (opts.prepareNext) {
				armNow()
				prepareNext()
			}
			if (opts.preloadNextOnEnding) preloadNext()
			return
		}

		// Only a music player can crossfade — the method is not on the core
		// composition — so a plugin registered on a video player skips it
		// rather than failing at a cast.
		if (music == null) return

		// Called by hand it means now; the timer path arms and waits for the last seconds.
		armNow()
		startFade()
	}

	// What plays next, through the generator when there is one and the player's
	// own order when there is not — the same answer [advance] acts on, so a
	// preload cannot warm a track the advance is not going to play.
	private fun resolveNext(): PlaylistItem? {
		val generator: PlaylistGenerator =
			opts.generator ?: return player.peekNext() ?: wrapTarget()
		val queue: List<PlaylistItem> = player.queue()
		// The items, not the count. A generator that scores tracks by what they
		// are cannot do it from a size, and the count-only overload is what it
		// falls back to.
		val target: Int = generator.next(queue, player.index()) ?: return null
		return queue.getOrNull(target)
	}

	// [resolveNext]'s answer for the current transition, cached rather than
	// re-derived: SmartShuffleGenerator draws random and mutates its own
	// history on every call, so asking twice can draw two different tracks.
	// Cleared by the CoreEvents.Item listener in [use].
	private var pendingNext: PlaylistItem? = null

	// Repeat ALL at the end of the queue wraps to the first track, the same answer next() gives.
	private fun wrapTarget(): PlaylistItem? =
		if (player.repeatState() == RepeatState.ALL) player.queue().firstOrNull() else null

	// What the end of this track leads to; null when it repeats or nothing follows.
	private fun comingTrack(): PlaylistItem? = if (player.repeatState() == RepeatState.ONE) null else resolveNextCached()

	private fun resolveNextCached(): PlaylistItem? {
		pendingNext?.let { return it }
		val resolved: PlaylistItem = resolveNext() ?: return null
		pendingNext = resolved
		return resolved
	}

	/**
	 * Move on now, whether or not the track ended.
	 *
	 * Public because the web's is: a chrome's next button and a voice command
	 * both want the generator's answer rather than the player's raw next().
	 */
	public suspend fun advance() {
		if (opts.generator == null) {
			// The source is what lets repeat ONE repeat; a bare next() reads as a user skip.
			player.next(autoAdvance)
			return
		}

		// Null is end of queue, which is a normal outcome. Falling back to the
		// player's own next() here would make a generator that said "stop"
		// advance anyway, and a radio that ended would loop instead.
		//
		// Through the same cache as preload/crossfade, so this plays the
		// track that was actually warmed.
		val next: PlaylistItem = resolveNextCached() ?: return
		player.item(next.id)
	}

	/** What the generator says is next, without moving. */
	public fun peekNext(): Int? {
		val generator: PlaylistGenerator = opts.generator ?: return null
		return generator.next(player.queue(), player.index())
	}
}
