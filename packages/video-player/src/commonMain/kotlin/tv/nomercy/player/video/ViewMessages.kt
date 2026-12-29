// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.plugins.message.MessagePlugin

// The event is for a host that listens for it; the plugin holds the text.
internal fun NMVideoPlayer.postMessage(
	text: String,
	ms: Double? = null,
) {
	emit(VideoEvents.DisplayMessage, DisplayMessage(text, ms))
	messagePlugin()?.show(text, ms?.toLong() ?: 0)
}

internal fun NMVideoPlayer.dropMessage() {
	emit(VideoEvents.RemoveMessage, Unit)
	messagePlugin()?.hide()
}

private fun NMVideoPlayer.messagePlugin(): MessagePlugin? = getPlugin(MessagePlugin.id) as? MessagePlugin
