// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import tv.nomercy.player.core.media.PlaylistItem

// The queue's shape after a change. A view that only redraws needs this and
// nothing else. [source] is what the caller of the change said it was.
public data class QueueChange(
	val items: List<PlaylistItem>,
	val source: String? = null,
)

// [from] is where the new items start, so a list can animate the arrival
// without diffing the whole queue.
public data class QueueAppend(
	val items: List<PlaylistItem>,
	val from: Int,
	val source: String? = null,
)

public data class QueuePrepend(
	val items: List<PlaylistItem>,
	val source: String? = null,
)

public data class QueueInsert(
	val items: List<PlaylistItem>,
	val index: Int,
	val source: String? = null,
)

// Carries the item and where it was, because by the time a listener runs
// neither can be looked up any more.
public data class QueueRemove(
	val id: String,
	val index: Int,
	val item: PlaylistItem,
	val source: String? = null,
)

public data class QueueMove(
	val from: Int,
	val to: Int,
	val source: String? = null,
)

public data class QueueClear(
	val previousLength: Int,
	val source: String? = null,
)
