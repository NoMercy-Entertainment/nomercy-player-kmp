// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

// Where a host puts its own control instead of ours.
//
// Guidance rather than walls. The chrome ships opinionated because most
// consumers want a player rather than a construction kit, and the ones who want
// something else should not have to fork the library or reimplement the state
// machine to get it. A slot replaces one piece; several slots replace most of
// it; the router replaces all of it. None of those is a special case.
//
// Every slot is handed the same state and the same commands the default gets,
// which is the part that makes this an override rather than an escape hatch. A
// replacement transport row still drives the engine through the same seam, so it
// cannot drift into reading the player directly and going stale.
// A television draws only backdrop, overlays and styledSubtitles: the bars have
// their own D-pad focus machine that a host's composable is not part of, and
// subtitleExtras and artwork belong to the phone and desktop menus.
public data class ChromeSlots(
	val topBar: ChromeSlot? = null,
	val transport: ChromeSlot? = null,
	val scrubber: ChromeSlot? = null,
	// Behind the picture rather than over it: an app with artwork for what is
	// playing draws it here while nothing has decoded yet. The library has no
	// image loader and no business having one — a backdrop is a URL an
	// application already knows how to fetch, and shipping a fetcher would be
	// shipping a second one beside the one it already has.
	val backdrop: ChromeSlot? = null,
	// Over everything, and additive rather than replacing: a skip-intro button
	// and a cast banner are the host's features, not the chrome's.
	val overlays: ChromeSlot? = null,
	// Beside the plain cues and at the same depth — over the picture, under the
	// bar. ASS carries its own positions and arrives as images rather than as
	// text, so it cannot go through the cue layer; drawing it in `overlays`
	// instead would put a sign pinned to a character's shirt on top of the
	// transport controls.
	val styledSubtitles: ChromeSlot? = null,
	/**
	 * Extra rows appended to the subtitle pane, for a host that can offer more
	 * than the tracks already on the item — fetching subtitles from a provider,
	 * say. The library has no opinion about where those come from, and a host
	 * that has none passes nothing.
	 */
	val subtitleExtras: ChromeSlot? = null,
	val artwork: ChromeArtwork? = null,
)

// One piece of chrome, given what every piece is given.
public typealias ChromeSlot = @Composable (ChromeState, ChromeCommands) -> Unit

// One picture, and the box it has to fill.
//
// The modifier is not a courtesy: the caller has already sized and clipped the
// slot, so an implementation that ignores it draws outside the corner radius it
// was given. Fill it and nothing else.
public typealias ChromeArtwork = @Composable (url: String, modifier: Modifier) -> Unit

// So a host can furnish the slots once around its whole player screen rather
// than at each call. A composition local rather than a parameter because the
// thing wanting to override is usually a layer or two above the thing mounting
// the player, and threading it down is where one call site keeps the default and
// nobody notices.
public val LocalChromeSlots: ProvidableCompositionLocal<ChromeSlots> = compositionLocalOf { ChromeSlots() }
