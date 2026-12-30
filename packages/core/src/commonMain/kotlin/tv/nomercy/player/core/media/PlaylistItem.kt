// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.media

import tv.nomercy.player.core.device.SourceOffer

// A queue item. Kotlin mirror of the web BasePlaylistItem.
//
// Three fields, and each one is here because the core genuinely needs it: the
// id identifies the item across a reorder, the url is what gets loaded, and the
// title is what a chrome shows before any metadata arrives. Artwork, duration,
// per-library subtypes and the rest belong to the libraries that use them.
public interface PlaylistItem {
	public val id: String
	public val url: String
	public val title: String?

	/** Immutable items may share their value. Hosts with mutable fields return a detached copy of their own type. */
	public fun snapshot(): PlaylistItem = this

	/** Backdrop image URL. The cast sender passes it to the receiver. */
	public val backdrop: String? get() = null

	/** CSS color for the cast receiver's accent. */
	public val themeColor: String? get() = null

	/** Every source of this item the player may choose from. Null: [url] plays as it is. */
	public val offer: SourceOffer? get() = null

	/** True for a live transcode: a piece that is not there yet is waited for, not skipped. */
	public val madeWhilePlaying: Boolean get() = false
}
