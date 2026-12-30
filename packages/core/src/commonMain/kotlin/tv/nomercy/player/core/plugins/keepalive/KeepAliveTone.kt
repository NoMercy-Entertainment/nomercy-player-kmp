// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.keepalive

public interface KeepAliveTone {
	public fun start()

	public fun stop()

	public val isRunning: Boolean
}

// The platform with nothing to keep awake through an HDMI-ARC/AVR link —
// desktop speakers and phone speakers do not sleep the way a television's
// audio return channel does.
public object NoKeepAliveTone : KeepAliveTone {
	override fun start(): Unit = Unit

	override fun stop(): Unit = Unit

	override val isRunning: Boolean = false
}
