// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.PlayerStreamRegistry
import tv.nomercy.player.core.ports.StreamFactoryOptions
import tv.nomercy.player.core.ports.StreamRegistry
import tv.nomercy.player.core.ports.StreamSource

internal class StreamPlayback {
	var factories: PlayerStreamRegistry = StreamRegistry()
	private var active: StreamSource? = null

	fun create(options: StreamFactoryOptions): StreamSource? =
		factories.resolveCustom(options.url, options.contentType)?.create(options.copy(registry = factories))

	suspend fun open(
		engine: MediaBackend,
		url: String,
		options: LoadOptions,
	) {
		release()
		val source = create(StreamFactoryOptions(url, headers = options.headersAt(url)))
		if (source == null) {
			engine.load(url, options)
			return
		}

		// Stop can release the source while attach is suspended.
		active = source
		runCatching { source.attach() }
			.onFailure { if (active === source) release() }
			.getOrThrow()
	}

	fun release() {
		val source = active ?: return
		active = null
		source.destroy()
	}
}
