// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Build
import android.util.Log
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

// Asks the display for the film's rate. API 31+ asks the surface with ALWAYS (the system
// applies the viewer's match-frame-rate setting); a TV that may go black for it is asked
// through the window too. API 29-30 asks the window, on a TV only.
internal class FrameRateMatcher(
	private val sdkInt: Int,
	private val isTv: Boolean,
	private val supportedModes: () -> List<PanelMode>,
	private val activeMode: () -> PanelMode?,
	private val target: FrameRateTarget,
	// False when the system switches only without a black screen, or not at all.
	private val mayBlank: () -> Boolean = { true },
) {
	private var requested: Float = NONE
	private var requestedMode: Boolean = false

	// True when this asked for a rate the screen has to switch for.
	fun onContentFrameRate(fps: Float): Boolean {
		if (!(fps > 0f) || abs(fps - requested) < SAME_RATE_HZ) return false
		val changes: Boolean = switchesScreen(fps)
		return when {
			sdkInt >= Build.VERSION_CODES.S -> {
				requestFromSurface(fps)
				// A surface with no running frames is not listened to, so a film held before
				// its first frame needs the window to move the screen.
				if (changes && isTv) requestFromWindow(fps) else releaseStaleWindow(fps)
				changes
			}
			sdkInt >= Build.VERSION_CODES.Q && isTv -> {
				requestFromWindow(fps)
				changes
			}
			else -> false
		}
	}

	// A mode the window still holds for an earlier film would outweigh the new request.
	private fun releaseStaleWindow(fps: Float) {
		val active: PanelMode = activeMode() ?: return
		if (!requestedMode || DisplayModeMatcher.pick(fps, active, listOf(active)) != null) return
		target.setPreferredMode(0)
		requestedMode = false
	}

	private fun switchesScreen(fps: Float): Boolean {
		val active: PanelMode = activeMode() ?: return false
		val shownAlready: Boolean = DisplayModeMatcher.pick(fps, active, listOf(active)) != null
		return mayBlank() && !shownAlready && DisplayModeMatcher.pick(fps, active, supportedModes()) != null
	}

	// Safe to call when nothing was asked: the display is then already free.
	fun clear() {
		if (requested == NONE && !requestedMode) return
		if (sdkInt >= Build.VERSION_CODES.S && requested != NONE) {
			target.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS)
		}
		if (requestedMode) target.setPreferredMode(0)
		requested = NONE
		requestedMode = false
	}

	private fun requestFromSurface(fps: Float) {
		requested = fps
		target.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS)
	}

	private fun requestFromWindow(fps: Float) {
		val active: PanelMode = activeMode() ?: return
		val mode: PanelMode = DisplayModeMatcher.pick(fps, active, supportedModes()) ?: return
		requested = fps
		requestedMode = true
		target.setPreferredMode(mode.id)
	}

	private companion object {
		const val NONE: Float = -1f

		// An estimate wobbles in the fourth decimal; that is the same film.
		const val SAME_RATE_HZ: Float = 0.005f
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
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
		val live: Surface = surface?.takeIf { it.isValid } ?: return
		runCatching { live.setFrameRate(fps, compatibility, strategy) }
			.onFailure { Log.w("FrameRateMatcher", "the screen refused $fps fps (${it::class.simpleName})", it) }
	}

	override fun setPreferredMode(modeId: Int) {
		val host: Window = window ?: return
		host.attributes = host.attributes.also { it.preferredDisplayModeId = modeId }
	}
}
