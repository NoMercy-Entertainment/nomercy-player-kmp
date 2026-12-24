// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.device.platformDeviceCapabilities
import tv.nomercy.player.core.ports.PlatformContext

internal const val NANOS_PER_MILLI: Long = 1_000_000L

// Xperia lead sweep: 14 ms read 50% at offset 0, 22 ms 89%, 27 ms 99% of frames.
internal const val DISPLAY_LEAD_NS: Long = 27 * NANOS_PER_MILLI

private const val TV_60HZ_LEAD_NS = 31 * NANOS_PER_MILLI
private val SIXTY_HERTZ = 59f..61f

// The 60 Hz Google TV counter test missed fewer refreshes with 31 ms of
// preparation. Only the handoff changes. The subtitle time remains the video PTS.
internal fun displayLeadNs(refreshHz: Float?): Long =
	if (refreshHz != null && refreshHz in SIXTY_HERTZ) TV_60HZ_LEAD_NS else DISPLAY_LEAD_NS

internal fun subtitleDisplayLead(context: Context): Long {
	val formFactor = platformDeviceCapabilities(PlatformContext(context)).formFactor
	if (formFactor != FormFactor.Tv) return DISPLAY_LEAD_NS
	val displays = context.getSystemService(DisplayManager::class.java)
	return displayLeadNs(displays?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate)
}

// Read again on every new timeline: a frame-rate match changes the refresh rate.
internal fun displayLeadProvider(context: Context): () -> Long = { subtitleDisplayLead(context) }
