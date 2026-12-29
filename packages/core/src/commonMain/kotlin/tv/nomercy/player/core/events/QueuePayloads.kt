// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import tv.nomercy.player.core.media.PlaylistItem

// The hidden constructor and copy of each class are the shapes from before `source`, kept so
// an app built against them keeps running.
private const val BEFORE_SOURCE = "The shape without source, for apps built against it."

// The queue's shape after a change. A view that only redraws needs this and
// nothing else. [source] is what the caller of the change said it was.
public data class QueueChange(
	val items: List<PlaylistItem>,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(items: List<PlaylistItem>) : this(items, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(items: List<PlaylistItem> = this.items): QueueChange = QueueChange(items, source)
}

// [from] is where the new items start, so a list can animate the arrival
// without diffing the whole queue.
public data class QueueAppend(
	val items: List<PlaylistItem>,
	val from: Int,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(items: List<PlaylistItem>, from: Int) : this(items, from, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(
		items: List<PlaylistItem> = this.items,
		from: Int = this.from,
	): QueueAppend = QueueAppend(items, from, source)
}

public data class QueuePrepend(
	val items: List<PlaylistItem>,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(items: List<PlaylistItem>) : this(items, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(items: List<PlaylistItem> = this.items): QueuePrepend = QueuePrepend(items, source)
}

public data class QueueInsert(
	val items: List<PlaylistItem>,
	val index: Int,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(items: List<PlaylistItem>, index: Int) : this(items, index, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(
		items: List<PlaylistItem> = this.items,
		index: Int = this.index,
	): QueueInsert = QueueInsert(items, index, source)
}

// Carries the item and where it was, because by the time a listener runs
// neither can be looked up any more.
public data class QueueRemove(
	val id: String,
	val index: Int,
	val item: PlaylistItem,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(id: String, index: Int, item: PlaylistItem) : this(id, index, item, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(
		id: String = this.id,
		index: Int = this.index,
		item: PlaylistItem = this.item,
	): QueueRemove = QueueRemove(id, index, item, source)
}

public data class QueueMove(
	val from: Int,
	val to: Int,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(from: Int, to: Int) : this(from, to, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(
		from: Int = this.from,
		to: Int = this.to,
	): QueueMove = QueueMove(from, to, source)
}

public data class QueueClear(
	val previousLength: Int,
	val source: String? = null,
) {
	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public constructor(previousLength: Int) : this(previousLength, null)

	@Deprecated(BEFORE_SOURCE, level = DeprecationLevel.HIDDEN)
	public fun copy(previousLength: Int = this.previousLength): QueueClear = QueueClear(previousLength, source)
}
