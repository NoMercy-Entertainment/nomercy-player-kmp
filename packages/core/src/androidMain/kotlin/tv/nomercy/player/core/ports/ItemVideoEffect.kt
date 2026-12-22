// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.Effect
import tv.nomercy.player.core.media.PlaylistItem

/** An optional effect whose renderer is needed only for certain playlist items. */
public interface ItemVideoEffect : () -> Effect {
	public fun supports(item: PlaylistItem): Boolean
}

internal fun (() -> Effect)?.enabledFor(item: PlaylistItem?): Boolean =
	when (this) {
		null -> false
		is ItemVideoEffect -> item != null && supports(item)
		else -> true
	}

internal fun (() -> Effect)?.createIfEnabled(enabled: Boolean): Effect? = if (enabled) this?.invoke() else null
