// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.events.EventKey

public enum class FullscreenState(
	public val token: String,
) {
	OFF("off"),
	ON("on"),
}

public enum class PipState(
	public val token: String,
) {
	OFF("off"),
	ON("on"),
}

public enum class TheaterState(
	public val token: String,
) {
	OFF("off"),
	ON("on"),
}

internal class ViewModes(
	private val player: NMVideoPlayer,
) {
	private val active = mutableSetOf<EventKey<ViewModeChange>>()

	val fullscreen: Boolean get() = VideoEvents.Fullscreen in active
	val pip: Boolean get() = VideoEvents.Pip in active
	val theater: Boolean get() = VideoEvents.Theater in active

	fun set(
		mode: EventKey<ViewModeChange>,
		enabled: Boolean,
	) {
		if (enabled == (mode in active)) return
		if (enabled) {
			if (mode == VideoEvents.Fullscreen) clear() else set(VideoEvents.Fullscreen, false)
			active.add(mode)
		} else {
			active.remove(mode)
		}
		player.emit(mode, ViewModeChange(enabled))
	}

	fun clear() {
		active.toList().forEach { set(it, false) }
	}
}
