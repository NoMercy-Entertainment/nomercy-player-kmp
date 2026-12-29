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

import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.ShuffleState
import tv.nomercy.player.core.ports.LoadOptions

internal interface QueueStepMethods {
	/** Go to the next item. */
	suspend fun next(opts: ActionOptions)

	/** Go to the item before this one. */
	suspend fun previous(opts: ActionOptions)

	/** What repeats; with a value, set it. */
	fun repeatState(): RepeatState

	suspend fun repeatState(
		value: RepeatState,
		opts: ActionOptions,
	)

	/** Whether the order is shuffled; with a value, set it. */
	fun shuffleState(): ShuffleState

	suspend fun shuffleState(
		value: ShuffleState,
		opts: ActionOptions,
	)
}

internal interface QueueAddMethods {
	/** Add at the end of the queue. */
	fun queueAppend(
		items: List<PlaylistItem>,
		opts: ActionOptions,
	)

	fun queueAppend(
		item: PlaylistItem,
		opts: ActionOptions,
	)

	/** Add at the start of the queue. */
	fun queuePrepend(
		items: List<PlaylistItem>,
		opts: ActionOptions,
	)

	fun queuePrepend(
		item: PlaylistItem,
		opts: ActionOptions,
	)

	/** Add at a place in the queue. */
	fun queueInsert(
		items: List<PlaylistItem>,
		index: Int,
		opts: ActionOptions,
	)

	fun queueInsert(
		item: PlaylistItem,
		index: Int,
		opts: ActionOptions,
	)
}

internal interface QueueListMethods {
	/** The items in play order; with a list, replace them. */
	fun queue(): List<PlaylistItem>

	fun queue(
		items: List<PlaylistItem>,
		opts: ActionOptions,
	)

	/** Remove the item with this id. */
	fun queueRemove(
		id: String,
		opts: ActionOptions,
	)

	/** Remove the item at a place. */
	fun queueRemoveAt(
		index: Int,
		opts: ActionOptions,
	)

	/** Move an item to another place. */
	fun queueMove(
		from: Int,
		to: Int,
		opts: ActionOptions,
	)

	/** Empty the queue. */
	fun queueClear(opts: ActionOptions)

	/** Put the queue in a random order. */
	fun queueShuffle(opts: ActionOptions)

	/** Order the queue with a comparison. */
	fun queueSort(
		comparator: Comparator<PlaylistItem>,
		opts: ActionOptions,
	)
}

internal interface QueueCursorMethods {
	/** The current item; with a target, go to it. */
	fun item(): PlaylistItem?

	suspend fun item(
		id: String,
		autoplay: Boolean,
	)

	suspend fun item(
		id: String,
		opts: LoadOptions,
	)

	/** The zero-based place of the current item, -1 without one. */
	fun index(): Int

	/** Go to an item by its one-based position. */
	fun seekToIndex(
		position: Int,
		opts: ActionOptions,
	)

	/** The item that comes next, without going to it. */
	fun peekNext(): PlaylistItem?

	/** The item before, without going to it. */
	fun peekPrevious(): PlaylistItem?

	/** How many items the queue has. */
	fun queueLength(): Int

	/** The zero-based place of the item with this id, -1 when absent. */
	fun queueIndexOf(id: String): Int
}

internal interface QueueStartMethods {
	/** Play an item of the queue. */
	suspend fun playItem(
		id: String,
		opts: LoadOptions,
	)

	suspend fun playItem(
		item: PlaylistItem,
		opts: LoadOptions,
	)

	suspend fun playItem(
		index: Int,
		opts: LoadOptions,
	)

	suspend fun playItem(
		matching: (PlaylistItem) -> Boolean,
		opts: LoadOptions,
	)

	/** Replace the queue and play from it. */
	suspend fun playNow(
		items: List<PlaylistItem>,
		startId: String?,
		opts: LoadOptions,
	)

	suspend fun playNow(
		items: List<PlaylistItem>,
		start: PlaylistItem,
		opts: LoadOptions,
	)

	suspend fun playNow(
		items: List<PlaylistItem>,
		startIndex: Int,
		opts: LoadOptions,
	)

	suspend fun playNow(
		items: List<PlaylistItem>,
		matching: (PlaylistItem) -> Boolean,
		opts: LoadOptions,
	)
}

internal interface BacklogMethods {
	/** The items already played; with a list, replace them. */
	fun backlog(): List<PlaylistItem>

	fun backlog(items: List<PlaylistItem>)

	/** Add to the played items. */
	fun backlogAppend(items: List<PlaylistItem>)

	/** Remove a played item by id. */
	fun backlogRemove(id: String)

	/** Empty the played items. */
	fun backlogClear()
}

/** The queue, the current item, repeat, shuffle and the played items. */
internal interface QueueMethods :
	QueueStepMethods,
	QueueAddMethods,
	QueueListMethods,
	QueueCursorMethods,
	QueueStartMethods,
	BacklogMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class QueueMethodsProof(
	private val player: ComposedPlayer,
) : QueueMethods {
	override suspend fun next(opts: ActionOptions): Unit = player.next(opts)

	override suspend fun previous(opts: ActionOptions): Unit = player.previous(opts)

	override fun repeatState(): RepeatState = player.repeatState()

	override suspend fun repeatState(
		value: RepeatState,
		opts: ActionOptions,
	): Unit = player.repeatState(value, opts)

	override fun shuffleState(): ShuffleState = player.shuffleState()

	override suspend fun shuffleState(
		value: ShuffleState,
		opts: ActionOptions,
	): Unit = player.shuffleState(value, opts)

	override fun queueAppend(
		items: List<PlaylistItem>,
		opts: ActionOptions,
	): Unit = player.queueAppend(items, opts)

	override fun queueAppend(
		item: PlaylistItem,
		opts: ActionOptions,
	): Unit = player.queueAppend(item, opts)

	override fun queuePrepend(
		items: List<PlaylistItem>,
		opts: ActionOptions,
	): Unit = player.queuePrepend(items, opts)

	override fun queuePrepend(
		item: PlaylistItem,
		opts: ActionOptions,
	): Unit = player.queuePrepend(item, opts)

	override fun queueInsert(
		items: List<PlaylistItem>,
		index: Int,
		opts: ActionOptions,
	): Unit = player.queueInsert(items, index, opts)

	override fun queueInsert(
		item: PlaylistItem,
		index: Int,
		opts: ActionOptions,
	): Unit = player.queueInsert(item, index, opts)

	override fun queue(): List<PlaylistItem> = player.queue()

	override fun queue(
		items: List<PlaylistItem>,
		opts: ActionOptions,
	): Unit = player.queue(items, opts)

	override fun queueRemove(
		id: String,
		opts: ActionOptions,
	): Unit = player.queueRemove(id, opts)

	override fun queueRemoveAt(
		index: Int,
		opts: ActionOptions,
	): Unit = player.queueRemoveAt(index, opts)

	override fun queueMove(
		from: Int,
		to: Int,
		opts: ActionOptions,
	): Unit = player.queueMove(from, to, opts)

	override fun queueClear(opts: ActionOptions): Unit = player.queueClear(opts)

	override fun queueShuffle(opts: ActionOptions): Unit = player.queueShuffle(opts)

	override fun queueSort(
		comparator: Comparator<PlaylistItem>,
		opts: ActionOptions,
	): Unit = player.queueSort(comparator, opts)

	override fun item(): PlaylistItem? = player.item()

	override suspend fun item(
		id: String,
		autoplay: Boolean,
	): Unit = player.item(id, autoplay)

	override suspend fun item(
		id: String,
		opts: LoadOptions,
	): Unit = player.item(id, opts)

	override fun index(): Int = player.index()

	override fun seekToIndex(
		position: Int,
		opts: ActionOptions,
	): Unit = player.seekToIndex(position, opts)

	override fun peekNext(): PlaylistItem? = player.peekNext()

	override fun peekPrevious(): PlaylistItem? = player.peekPrevious()

	override fun queueLength(): Int = player.queueLength()

	override fun queueIndexOf(id: String): Int = player.queueIndexOf(id)

	override suspend fun playItem(
		id: String,
		opts: LoadOptions,
	): Unit = player.playItem(id, opts)

	override suspend fun playItem(
		item: PlaylistItem,
		opts: LoadOptions,
	): Unit = player.playItem(item, opts)

	override suspend fun playItem(
		index: Int,
		opts: LoadOptions,
	): Unit = player.playItem(index, opts)

	override suspend fun playItem(
		matching: (PlaylistItem) -> Boolean,
		opts: LoadOptions,
	): Unit = player.playItem(matching, opts)

	override suspend fun playNow(
		items: List<PlaylistItem>,
		startId: String?,
		opts: LoadOptions,
	): Unit = player.playNow(items, startId, opts)

	override suspend fun playNow(
		items: List<PlaylistItem>,
		start: PlaylistItem,
		opts: LoadOptions,
	): Unit = player.playNow(items, start, opts)

	override suspend fun playNow(
		items: List<PlaylistItem>,
		startIndex: Int,
		opts: LoadOptions,
	): Unit = player.playNow(items, startIndex, opts)

	override suspend fun playNow(
		items: List<PlaylistItem>,
		matching: (PlaylistItem) -> Boolean,
		opts: LoadOptions,
	): Unit = player.playNow(items, matching, opts)

	override fun backlog(): List<PlaylistItem> = player.backlog()

	override fun backlog(items: List<PlaylistItem>): Unit = player.backlog(items)

	override fun backlogAppend(items: List<PlaylistItem>): Unit = player.backlogAppend(items)

	override fun backlogRemove(id: String): Unit = player.backlogRemove(id)

	override fun backlogClear(): Unit = player.backlogClear()
}
