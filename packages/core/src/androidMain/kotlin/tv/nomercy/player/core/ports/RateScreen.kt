// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display

// A seam rather than the DisplayManager, so a test says which modes the screen has.
internal interface RateScreen {
	fun modes(): List<PanelMode>

	fun activeMode(): PanelMode?

	// Whether the system may go black to switch its rate.
	fun blanksOnSwitch(): Boolean
}

internal class AndroidRateScreen(
	context: Context,
) : RateScreen {
	private val manager: DisplayManager? = context.getSystemService(DisplayManager::class.java)

	override fun modes(): List<PanelMode> = display()?.supportedModes?.map(::infoOf).orEmpty()

	override fun activeMode(): PanelMode? = display()?.mode?.let(::infoOf)

	// Android 10 and 11 take a mode id from the window, and that switch is never seamless.
	override fun blanksOnSwitch(): Boolean =
		Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
			manager?.matchContentFrameRateUserPreference == DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS

	private fun display(): Display? = manager?.getDisplay(Display.DEFAULT_DISPLAY)

	private fun infoOf(mode: Display.Mode): PanelMode =
		PanelMode(mode.physicalWidth, mode.physicalHeight, mode.refreshRate, mode.modeId)
}
