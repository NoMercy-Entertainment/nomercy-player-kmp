// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.media

import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.ports.ShuffleStrategy

/** The list behind the queue and the backlog. [MediaList] unless `PlayerConfig.mediaList` gives another. */
@Suppress("TooManyFunctions", "ComplexInterface")
public interface PlayerMediaList<T : PlaylistItem> {
	public fun setShuffleStrategy(strategy: ShuffleStrategy)

	public fun get(): List<T>

	public fun length(): Int

	public fun currentIndex(): Int

	public fun current(): T?

	public fun peekNext(): T?

	public fun peekPrevious(): T?

	public fun indexOf(id: String): Int

	public fun set(items: List<T>)

	public fun append(items: List<T>)

	public fun prepend(items: List<T>)

	public fun insert(
		items: List<T>,
		index: Int,
	)

	public fun remove(id: String)

	public fun removeAt(index: Int)

	public fun move(
		from: Int,
		to: Int,
	)

	public fun clear()

	public fun shuffle()

	public fun sort(comparator: Comparator<T>)

	public fun replaceItem(
		id: String,
		item: T,
	)

	public fun setCurrent(index: Int)

	public fun setCurrent(item: T)

	public fun setCurrent(id: String)

	public fun setCurrent(predicate: (T) -> Boolean)

	public fun onChange(fn: (MediaListChange<T>) -> Unit): Subscription

	public fun onAppend(fn: (MediaListAppend<T>) -> Unit): Subscription

	public fun onPrepend(fn: (MediaListPrepend<T>) -> Unit): Subscription

	public fun onInsert(fn: (MediaListInsert<T>) -> Unit): Subscription

	public fun onRemove(fn: (MediaListRemove<T>) -> Unit): Subscription

	public fun onMove(fn: (MediaListMove) -> Unit): Subscription

	public fun onClear(fn: (MediaListClear) -> Unit): Subscription

	public fun onShuffle(fn: (MediaListChange<T>) -> Unit): Subscription

	public fun onSort(fn: (MediaListChange<T>) -> Unit): Subscription

	public fun onCurrent(fn: (MediaListCurrent<T>) -> Unit): Subscription

	public fun dispose()
}
