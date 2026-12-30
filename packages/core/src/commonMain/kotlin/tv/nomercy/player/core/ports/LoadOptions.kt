// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.RecoveryLimits

// How to start a piece of media. Everything defaults, so loading something and
// leaving it paused at the beginning is the zero-argument case.
public data class LoadOptions(
	val startPositionMs: Long = 0L,
	val autoplay: Boolean = false,
	val headers: Map<String, String> = emptyMap(),
	// The engine can select the saved language during preparation, before any sound plays.
	val preferredAudioLanguage: String? = null,
	// Start at 0 even though startPositionMs is 0: the viewer moved to this item with
	// next or previous, so its saved progress is not wanted. Without it a 0 means
	// "nothing asked" and PlayerContext puts the saved progress in its place.
	val startFresh: Boolean = false,
	/** What the url may play, chosen from the offer of the item. Empty: everything the url holds. */
	val sources: List<PlayableSource> = emptyList(),
	val slot: String = "current",
	/** Seconds. Zero skips saved progress. */
	val startAt: Double? = null,
	/** Seconds to reach the current gain. */
	val fadeIn: Double = 0.0,
) {
	init {
		require(slot == "current" || slot == "next")
		require(fadeIn.isFinite() && fadeIn >= 0.0)
	}

	// Bind only the final, authorised request. Never mutate options supplied by
	// the caller, which can be shared by the playing item and a pre-roll.
	internal var item: PlaylistItem? = null
		private set

	/** Whether the server still makes this source, and how long to wait for its pieces. */
	internal var sourceNow: SourceNow = SourceNow()

	/** Which of [headers] each request of the engine carries. Null: all of them go with every request. */
	internal var headerGate: HeaderGate? = null

	internal fun headersAt(url: String): Map<String, String> = headerGate?.headersFor(url, headers) ?: headers

	internal fun forItem(
		source: PlaylistItem,
		now: SourceNow = sourceNow,
		gate: HeaderGate? = headerGate,
	): LoadOptions =
		copy().also {
			it.item = source
			it.sourceNow = now
			it.headerGate = gate
		}
}

internal data class SourceNow(
	val isMadeNow: Boolean = false,
	val waitSeconds: Int = RecoveryLimits().noLineSeconds,
)
