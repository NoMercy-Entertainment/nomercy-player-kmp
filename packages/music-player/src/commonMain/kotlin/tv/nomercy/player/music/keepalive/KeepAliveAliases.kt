// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.keepalive

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import tv.nomercy.player.core.plugins.keepalive.defaultKeepAliveTone as sharedTone

@Deprecated("Use tv.nomercy.player.core.plugins.keepalive.KeepAliveTone")
public typealias KeepAliveTone = tv.nomercy.player.core.plugins.keepalive.KeepAliveTone

@Deprecated("Use tv.nomercy.player.core.plugins.keepalive.NoKeepAliveTone")
public typealias NoKeepAliveTone = tv.nomercy.player.core.plugins.keepalive.NoKeepAliveTone

@Deprecated("Use tv.nomercy.player.core.plugins.keepalive.defaultKeepAliveTone")
public fun defaultKeepAliveTone(): tv.nomercy.player.core.plugins.keepalive.KeepAliveTone = sharedTone()

@Deprecated("Use tv.nomercy.player.core.plugins.keepalive.KeepAliveGate and setOtherPlayback")
public class KeepAliveGate(
	tone: tv.nomercy.player.core.plugins.keepalive.KeepAliveTone,
	dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : tv.nomercy.player.core.plugins.keepalive.KeepAliveGate(tone, dispatcher) {
	public fun setVideoPlaying(playing: Boolean): Unit = setOtherPlayback(playing)

	public companion object {
		public const val IDLE_THRESHOLD_MS: Long = tv.nomercy.player.core.plugins.keepalive.KeepAliveGate.IDLE_THRESHOLD_MS
	}
}
