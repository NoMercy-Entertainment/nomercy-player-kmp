// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.InternalPlayerApi
import tv.nomercy.player.core.ports.MediaBackend

@InternalPlayerApi
public fun ComposedPlayer.routeThrough(
	inner: MediaBackend,
	outer: MediaBackend,
): () -> Unit {
	bridge.detach(inner)
	context.backend = outer
	bridge.attach(outer)

	return {
		if (context.backend === outer) {
			bridge.detach(outer)
			context.backend = inner
			bridge.attach(inner)
		}
	}
}
