// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import tv.nomercy.player.core.InternalPlayerApi
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.QueueAppend
import tv.nomercy.player.core.events.QueueChange
import tv.nomercy.player.core.events.QueueClear
import tv.nomercy.player.core.events.QueueInsert
import tv.nomercy.player.core.events.QueueMove
import tv.nomercy.player.core.events.QueuePrepend
import tv.nomercy.player.core.events.QueueRemove
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.media.PlayerMediaList
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.LoadOptions

// Owns the queue, the backlog and the cursor.
//
// The MediaList underneath already knows how to keep the cursor on the playing
// item. This controller's job is everything around that: republishing the
// list's changes on the player's own bus, and turning "play this one" into a
// cursor move plus a load.
//
// Wide because the queue API is wide — ten mutations, each with an event. The
// alternative is a consumer reaching into the MediaList directly, which is
// exactly the coupling this exists to prevent.
@Suppress("TooManyFunctions")
public open class QueueController(
	private val ctx: PlayerContext,
) {
	// Set when the player is composed. Without it the cursor still moves and
	// the item still loads; only autoplay needs a transport.
	public var transport: TransportController? = null

	// A queue replaced while an item was loading must not have the finished
	// load overwrite the newer choice. Every load carries the epoch it started
	// in and drops out if it is no longer current.
	private var epoch: Int = 0
	internal var scope: CoroutineScope? = null
	internal var afterItem: (() -> Unit)? = null
	internal var itemSubtitle: (() -> SubtitlePayload)? = null
	private var itemSubtitleAnnouncement: SubtitlePayload? = null
	private var call: ActionOptions? = null

	/** During a Subtitle listener, identifies the current item's selection replay, including an empty selection. */
	public fun isItemSubtitleAnnouncement(payload: SubtitlePayload): Boolean = payload === itemSubtitleAnnouncement

	private fun announceItemSubtitle() {
		val payload = itemSubtitle?.invoke() ?: return
		// Dispatch is synchronous. Compare by identity so an explicit selection
		// inside a listener remains distinct even when its index is identical.
		val previous = itemSubtitleAnnouncement
		itemSubtitleAnnouncement = payload
		try {
			ctx.emit(CoreEvents.Subtitle, payload)
		} finally {
			itemSubtitleAnnouncement = previous
		}
	}

	// Republishes the MediaList's own events on the player bus. Idempotent
	// because composition and a late setup both call it, and subscribing twice
	// would double every queue event.
	public fun wireQueue() {
		if (ctx.queueWired) return
		ctx.queueWired = true
		wire(ctx.queue)
		wireBacklog(ctx.backlog)
	}

	public fun queue(): List<PlaylistItem> = ctx.queue.get()

	public fun queue(items: List<PlaylistItem>) {
		epoch += 1
		ctx.queue.set(items.map(::ingest))
	}

	public fun queueLength(): Int = ctx.queue.length()

	public fun queueIndexOf(id: String): Int = ctx.queue.indexOf(id)

	public fun queueAppend(items: List<PlaylistItem>): Unit = ctx.queue.append(items.map(::ingest))

	public fun queuePrepend(items: List<PlaylistItem>): Unit = ctx.queue.prepend(items.map(::ingest))

	public fun queueInsert(
		items: List<PlaylistItem>,
		index: Int,
	): Unit = ctx.queue.insert(items.map(::ingest), index)

	public fun queueRemove(id: String): Unit = queueRemoveAt(ctx.queue.indexOf(id))

	public fun queueRemoveAt(index: Int) {
		val wasCurrent: Boolean = index >= 0 && index == ctx.queue.currentIndex()
		val wasPlaying: Boolean = ctx.playState == PlayState.PLAYING
		ctx.queue.removeAt(index)
		if (wasCurrent && ctx.engineItem != null) openSelected(wasPlaying)
	}

	public fun queueMove(
		from: Int,
		to: Int,
	): Unit = ctx.queue.move(from, to)

	public fun queueClear(): Unit = ctx.queue.clear()

	public fun queueShuffle(): Unit = ctx.queue.shuffle()

	public fun queueSort(comparator: Comparator<PlaylistItem>): Unit = ctx.queue.sort(comparator)

	public fun backlog(): List<PlaylistItem> = ctx.backlog.get()

	// Replacing the backlog wholesale is how a host restores one: a session
	// resumes and hands back the history it persisted, in one call rather than
	// an append per item that would emit a change event each time.
	public fun backlog(items: List<PlaylistItem>): Unit = ctx.backlog.set(items)

	public fun backlogAppend(items: List<PlaylistItem>): Unit = ctx.backlog.append(items)

	public fun backlogRemove(id: String): Unit = ctx.backlog.remove(id)

	public fun backlogClear(): Unit = ctx.backlog.clear()

	public fun item(): PlaylistItem? = ctx.queue.current()

	public fun index(): Int = ctx.queue.currentIndex()

	public fun peekNext(): PlaylistItem? = ctx.queue.peekNext()

	public fun peekPrevious(): PlaylistItem? = ctx.queue.peekPrevious()

	// Moves the cursor and, once the player is running, loads what it landed
	// on. Before setup it only moves the cursor: a host building a queue ahead
	// of time should not trigger playback by choosing a starting track.
	public suspend fun item(
		id: String,
		autoplay: Boolean = true,
		opts: LoadOptions = LoadOptions(),
	) {
		// Resolved first: without this, an id that is not in the queue leaves
		// the cursor alone and then reloads whatever was already playing.
		val index: Int = ctx.queue.indexOf(id)
		if (index < 0) return

		if (!mayChoose(id)) return

		select(index)
		loadSelected(autoplay, opts)
	}

	private fun select(index: Int) {
		if (index == ctx.queue.currentIndex()) announceCursorMove(item(), index) else ctx.queue.setCurrent(index)
	}

	private suspend fun loadSelected(
		autoplay: Boolean,
		opts: LoadOptions,
	) {
		val chosen: PlaylistItem = ctx.queue.current() ?: return
		if (ctx.phase in setOf(PlayerPhase.IDLE, PlayerPhase.DISPOSING, PlayerPhase.DISPOSED)) return

		val startedIn: Int = ++epoch
		val asked: Int = ctx.halts
		if (!ctx.loadSource(chosen, opts.copy(autoplay = false), playWhenReady = autoplay)) return
		val isWanted: Boolean = startedIn == epoch && asked == ctx.halts
		if (autoplay && isWanted) transport?.playAutomatically()
	}

	public suspend fun playItem(id: String): Unit = item(id, autoplay = true)

	// One-based, because it exists for "jump to track 3" from a UI that counts
	// the way people do. Out of range is ignored rather than clamped: jumping
	// to a track that is not there should do nothing, not play the last one.
	public fun seekToIndex(position: Int) {
		require(position > 0) { "seekToIndex is one-based; got $position" }
		if (position > ctx.queue.length()) return

		// The reference passes the ZERO-based index here, not the one-based
		// argument, so a listener reading args sees the same number on both
		// entry points.
		if (!mayChoose(position - 1)) return

		select(position - 1)
		openSelected(autoplay = true)
	}

	/** Names the item at [index] as current and asks the engine for nothing: the sound is elsewhere, or already there. */
	@InternalPlayerApi
	public fun moveCursor(index: Int) {
		val isInQueue: Boolean = index in 0 until ctx.queue.length()
		if (isInQueue && mayChoose(index)) ctx.queue.setCurrent(index)
	}

	private fun mayChoose(target: Any): Boolean = ctx.guardMutation("current", listOf(target))

	private fun openSelected(autoplay: Boolean) {
		val owner: CoroutineScope = scope ?: ctx.ownedScope.value
		owner.launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				if (item() == null) stopEmptyQueue() else loadSelected(autoplay, LoadOptions())
			} catch (failure: PlayerError) {
				if (!ctx.loadFailed) ctx.emit(CoreEvents.Error, failure.asEvent())
			}
		}
	}

	private suspend fun stopEmptyQueue() {
		ctx.endPlayback()
		ctx.transitionPhase(PlayerPhase.STOPPED)
		ctx.backend?.stop()
		ctx.offers?.leaveItem()
	}

	// The seam a library uses to normalise an item on the way in — resolving
	// relative urls, filling a title from metadata. Pass-through in core, which
	// has nothing to normalise against.
	internal var transformPlaylistItem: ((PlaylistItem) -> PlaylistItem)? = null

	protected open fun ingest(item: PlaylistItem): PlaylistItem = transformPlaylistItem?.invoke(item) ?: item

	/** Runs one queue change under the options of its call, which its events read. */
	internal fun <T> asCalled(
		opts: ActionOptions,
		change: () -> T,
	): T {
		val previous: ActionOptions? = call
		call = opts
		try {
			return change()
		} finally {
			call = previous
		}
	}

	private fun <T> tell(
		key: EventKey<T>,
		payload: (source: String?) -> T,
	) {
		if (call?.silent != true) ctx.emit(key, payload(call?.source))
	}

	private fun wireBacklog(list: PlayerMediaList<PlaylistItem>) {
		list.onChange { ctx.emit(CoreEvents.Backlog, QueueChange(it.items)) }
		list.onAppend { ctx.emit(CoreEvents.BacklogAppend, QueueAppend(it.items, it.from)) }
		list.onRemove { ctx.emit(CoreEvents.BacklogRemove, QueueRemove(it.id, it.index, it.item)) }
		list.onClear { ctx.emit(CoreEvents.BacklogClear, QueueClear(it.previousLength)) }
	}

	private fun wire(list: PlayerMediaList<PlaylistItem>) {
		list.onChange { change ->
			tell(CoreEvents.Queue) { QueueChange(change.items, it) }
			ctx.emit(CoreEvents.QueueMutated, Unit)
		}
		list.onAppend { added -> tell(CoreEvents.QueueAppend) { QueueAppend(added.items, added.from, it) } }
		list.onRemove { gone -> tell(CoreEvents.QueueRemove) { QueueRemove(gone.id, gone.index, gone.item, it) } }
		list.onClear { cleared -> tell(CoreEvents.QueueClear) { QueueClear(cleared.previousLength, it) } }
		list.onPrepend { added -> tell(CoreEvents.QueuePrepend) { QueuePrepend(added.items, it) } }
		list.onInsert { added -> tell(CoreEvents.QueueInsert) { QueueInsert(added.items, added.index, it) } }
		list.onMove { moved -> tell(CoreEvents.QueueMove) { QueueMove(moved.from, moved.to, it) } }
		list.onShuffle { change -> tell(CoreEvents.QueueShuffle) { QueueChange(change.items, it) } }
		list.onSort { change -> tell(CoreEvents.QueueSort) { QueueChange(change.items, it) } }

		// Another item became current. A reorder that only shifts the index is
		// heard as the queue change above, as on the web.
		list.onCurrent { announceCursorMove(it.item, it.index) }
	}

	// The position and duration still describe the OUTGOING item, because the
	// cursor moves before the media does. Dropped here rather than left for the
	// incoming item to inherit — a listener reading time() inside this very
	// event otherwise gets the previous item's end position and attributes it
	// to the new one.
	private fun announceCursorMove(
		item: PlaylistItem?,
		index: Int,
	) {
		val emptied = item == null && ctx.queue.length() == 0
		val hasSource = ctx.engineItem != null || ctx.failedOpen != null
		if (emptied && hasSource) openSelected(autoplay = false)
		if (ctx.mediaIsStale()) {
			ctx.internalCurrentTime = 0.0
			ctx.internalDuration = 0.0
		}
		ctx.emit(CoreEvents.Item, ItemChange(item, index))
		val pending = afterItem
		afterItem = null
		if (item === item()) pending?.invoke()
		if (item === item()) announceItemSubtitle()
	}
}
