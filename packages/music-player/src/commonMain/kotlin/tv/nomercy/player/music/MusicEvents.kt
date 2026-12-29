// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.EventKey

/** Every event of the music map. The name of a key is web's name; the payload type rides on the key. */
@Suppress("TooManyFunctions", "LargeClass")
public object MusicEvents {
	/** The player uses another engine now. */
	public val BackendChanged: EventKey<AudioBackendChange> = EventKey("backend:changed")

	/**
	 * Fires before `crossfadeTo(item, opts)` starts the dual-buffer fade.
	 * `data` mirrors `crossfadeStart`'s payload (`from` is the outgoing item,
	 * `duration` is already resolved from `opts.duration` /
	 * `options.crossfadeDefaults.duration` / `CROSSFADE_SECONDS`, 3 s). The unit of
	 * `duration` differs per platform (web: milliseconds, native: seconds); read
	 * `durationSeconds`, which is seconds on both. A listener may
	 * `preventDefault()` to cancel — no buffers are touched, `from` keeps
	 * playing, and `crossfadePrevented` fires instead of `crossfadeStart`.
	 */
	public val BeforeCrossfade: EventKey<BeforeEvent<Crossfade>> = EventKey("beforeCrossfade")

	/** The crossfade is done. */
	public val CrossfadeComplete: EventKey<tv.nomercy.player.music.CrossfadeComplete> = EventKey("crossfadeComplete")

	/** A listener refused the crossfade. */
	public val CrossfadePrevented: EventKey<tv.nomercy.player.music.CrossfadePrevented> =
		EventKey("crossfadePrevented")

	/**
	 * A crossfade to the next item started. The unit of `duration` differs per platform (web:
	 * milliseconds, native: seconds); `durationSeconds` is seconds on both.
	 */
	public val CrossfadeStart: EventKey<Crossfade> = EventKey("crossfadeStart")

	/** The player stopped getting data. */
	public val Stalled: EventKey<Unit> = EventKey("stalled")

	/** The player waits for data. */
	public val Waiting: EventKey<Unit> = EventKey("waiting")

	/** Every key of this object. */
	public val all: List<EventKey<*>> =
		listOf(
			BackendChanged,
			BeforeCrossfade,
			CrossfadeComplete,
			CrossfadePrevented,
			CrossfadeStart,
			Stalled,
			Waiting,
		)
}
