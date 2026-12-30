// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.CastState
import tv.nomercy.player.video.NMVideoPlayer

// The chrome plugin, if the host registered one, gets the live controller for
// as long as this chrome is composed. Without this its holdChrome() is a call
// into null — a handle that answers politely and does nothing, which is worse
// than not having one.
@Composable
internal fun HoldChromePlugin(
	player: NMVideoPlayer,
	controller: ChromeController,
) {
	val plugin: VideoUiPlugin? =
		remember(player) { player.getPlugin(VideoUiPlugin.id) as? VideoUiPlugin }
	DisposableEffect(plugin, controller) {
		plugin?.controller = controller
		onDispose { if (plugin?.controller === controller) plugin?.controller = null }
	}
	DisposableEffect(player, controller) {
		var held = false

		fun update(connected: Boolean) {
			if (held == connected) return
			held = connected
			if (held) controller.holdChrome() else controller.releaseChrome()
		}
		update(player.castState() == CastState.CONNECTED)
		val subscription = player.on(CoreEvents.CastState) { update(player.castState() == CastState.CONNECTED) }
		onDispose {
			subscription.dispose()
			update(false)
		}
	}
}
