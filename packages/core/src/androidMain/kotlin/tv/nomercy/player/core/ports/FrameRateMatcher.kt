// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Surface
import android.view.Window
import kotlin.math.abs

// A seam rather than a Surface, so the policy runs in a test with no display.
internal interface FrameRateTarget {
	fun setFrameRate(
		fps: Float,
		compatibility: Int,
		strategy: Int,
	)

	// Android 10 and 11 have no surface request; the window takes a mode id.
	fun setPreferredMode(modeId: Int)
}

// Asks the display to run at the film's rate, with the viewer's system strategy.
// Media3 1.9 offers only OFF and ONLY_IF_SEAMLESS, and a TV with no mode groups
// has no seamless switch, so Media3's own request is turned off.
internal class FrameRateMatcher(
	private val sdkInt: Int,
	private val userPreference: () -> Int,
	private val supportedModes: () -> List<PanelMode>,
	private val activeMode: () -> PanelMode?,
	private val target: FrameRateTarget,
) {
	private var requested: Float = NONE
	private var requestedStrategy: Int = Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
	private var requestedMode: Boolean = false

	fun onContentFrameRate(fps: Float) {
		if (!(fps > 0f) || abs(fps - requested) < SAME_RATE_HZ) return
		when {
			sdkInt >= Build.VERSION_CODES.S -> requestFromSurface(fps)
			sdkInt >= Build.VERSION_CODES.M -> requestFromWindow(fps)
		}
	}

	// Safe to call when nothing was asked: the display is then already free.
	fun clear() {
		if (requested == NONE && !requestedMode) return
		if (sdkInt >= Build.VERSION_CODES.S && requested != NONE) {
			target.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, requestedStrategy)
		}
		if (requestedMode) target.setPreferredMode(0)
		requested = NONE
		requestedMode = false
	}

	private fun requestFromSurface(fps: Float) {
		val strategy: Int = strategyFor(sdkInt, userPreference()) ?: return
		requested = fps
		requestedStrategy = strategy
		target.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, strategy)
	}

	private fun requestFromWindow(fps: Float) {
		val active: PanelMode = activeMode() ?: return
		val mode: PanelMode = DisplayModeMatcher.pick(fps, active, supportedModes()) ?: return
		requested = fps
		requestedMode = true
		target.setPreferredMode(mode.id)
	}

	companion object {
		private const val NONE: Float = -1f

		// An estimate wobbles in the fourth decimal; that is the same film.
		private const val SAME_RATE_HZ: Float = 0.005f

		// The viewer's system setting decides how hard to push. Before Android 14
		// the setting cannot be read, so only a seamless switch is asked for; the
		// alternative is a black screen the viewer never agreed to.
		fun strategyFor(
			sdkInt: Int,
			preference: Int,
		): Int? =
			if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
				Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
			} else {
				when (preference) {
					DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER -> null
					DisplayManager.MATCH_CONTENT_FRAMERATE_SEAMLESSS_ONLY -> Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
					else -> Surface.CHANGE_FRAME_RATE_ALWAYS
				}
			}
	}
}

// The real target: the surface the video is drawn on, and the window that
// hosts it.
internal class AndroidFrameRateTarget(
	private val surface: Surface?,
	private val window: Window?,
) : FrameRateTarget {
	override fun setFrameRate(
		fps: Float,
		compatibility: Int,
		strategy: Int,
	) {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
		val live: Surface = surface?.takeIf { it.isValid } ?: return
		runCatching {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
				live.setFrameRate(fps, compatibility, strategy)
			} else {
				live.setFrameRate(fps, compatibility)
			}
		}
	}

	override fun setPreferredMode(modeId: Int) {
		val host: Window = window ?: return
		host.attributes = host.attributes.also { it.preferredDisplayModeId = modeId }
	}
}
