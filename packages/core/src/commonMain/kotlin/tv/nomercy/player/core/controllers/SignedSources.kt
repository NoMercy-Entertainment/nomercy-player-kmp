// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.HeaderGate
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.SourceNow
import tv.nomercy.player.core.ports.UrlResolution
import kotlin.math.roundToLong

private const val MILLIS_PER_SECOND = 1000.0

internal fun LoadOptions.startingWith(start: SourceStart): LoadOptions =
	copy(
		startPositionMs =
			if (start.atSeconds.isSafeSeek()) (start.atSeconds * MILLIS_PER_SECOND).roundToLong() else startPositionMs,
		sources = start.sources,
	).also { it.sourceNow = SourceNow(start.isMadeNow) }

internal suspend fun PlayerContext.signedSource(
	item: PlaylistItem,
	address: String,
	effective: LoadOptions,
): Pair<String, LoadOptions> {
	val media = urls?.resolveUrl(address)?.href ?: address
	val url: String = auth?.resolveUrl(media) ?: media
	return url to withHeaders(item, auth?.mediaHeaders(url).orEmpty(), effective)
}

// A pre-roll cannot wait, so it takes what the controller knows now.
internal fun PlayerContext.signedNow(
	item: PlaylistItem,
	address: String,
	effective: LoadOptions,
): Pair<String, LoadOptions> {
	val media = UrlResolution.resolve(address, urls?.baseUrl()).href
	val url: String = auth?.transformUrl(media) ?: media
	return url to withHeaders(item, auth?.requestHeaders(url).orEmpty(), effective)
}

// A signed url covers one request: what a manifest names relative to it drops the query,
// so the engine gets headers too. Asked per url, so a public item gets none.
private fun PlayerContext.withHeaders(
	item: PlaylistItem,
	headers: Map<String, String>,
	effective: LoadOptions,
): LoadOptions {
	val carried: LoadOptions =
		if (headers.isEmpty()) effective else effective.copy(headers = effective.headers + headers)
	val isMadeNow: Boolean = effective.sourceNow.isMadeNow || item.madeWhilePlaying
	val gate: HeaderGate? = (auth as? ConfigAuthController)?.headerGate()
	return carried.forItem(item, SourceNow(isMadeNow, recoveryLimits().noLineSeconds), gate)
}
