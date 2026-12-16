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
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.Window

// Owned by the backend. Fed the track's declared rate, decoded frames (for a
// stream that declares none) and the video surface; it asks that surface for
// the film's rate and reports mode changes so HDR decisions can be redone.
internal class DisplayHandshake(
	context: Context,
	private val onDisplayChanged: () -> Unit,
) {
	private val manager: DisplayManager? = context.getSystemService(DisplayManager::class.java)
	private val main: Handler = Handler(Looper.getMainLooper())
	private val estimator: FrameRateEstimator = FrameRateEstimator()

	private var matcher: FrameRateMatcher? = null

	// What the film runs at, kept even with no surface yet: the tracks are known
	// before the view that will show them is mounted.
	private var contentFps: Float = 0f
	private var declaredByTrack: Boolean = false
	private var estimated: Boolean = false

	// A request is only worth making when asked for. Off leaves the panel alone.
	var enabled: Boolean = true

	private val listener: DisplayManager.DisplayListener =
		object : DisplayManager.DisplayListener {
			override fun onDisplayAdded(displayId: Int) = Unit

			override fun onDisplayRemoved(displayId: Int) = Unit

			override fun onDisplayChanged(displayId: Int) {
				if (displayId == Display.DEFAULT_DISPLAY) onDisplayChanged()
			}
		}

	fun start() {
		manager?.registerDisplayListener(listener, main)
	}

	fun stop() {
		manager?.unregisterDisplayListener(listener)
		matcher?.clear()
		matcher = null
	}

	// A new item: its rate is not known yet, and an estimate of the last one
	// would be wrong.
	fun newItem() {
		contentFps = 0f
		declaredByTrack = false
		estimated = false
		estimator.reset()
	}

	// The selected video track. NO_VALUE (-1) leaves the estimate to the frames.
	fun onTrackFrameRate(fps: Float) {
		if (fps <= 0f) {
			declaredByTrack = false
			return
		}
		declaredByTrack = true
		request(fps)
	}

	fun onFrame(presentationTimeUs: Long) {
		if (!enabled || settled()) return
		estimator.onFrame(presentationTimeUs)
		val rate: Float = estimator.rate() ?: return
		estimated = true
		request(rate)
	}

	private fun settled(): Boolean = declaredByTrack || estimated

	fun attach(
		surface: Surface?,
		window: Window?,
	) {
		matcher?.clear()
		matcher = null
		if (surface == null) return
		matcher =
			FrameRateMatcher(
				sdkInt = Build.VERSION.SDK_INT,
				userPreference = ::matchPreference,
				supportedModes = ::supportedModes,
				activeMode = ::activeMode,
				target = AndroidFrameRateTarget(surface, window),
			)
		if (contentFps > 0f && enabled) matcher?.onContentFrameRate(contentFps)
	}

	fun clear() {
		matcher?.clear()
	}

	private fun request(fps: Float) {
		contentFps = fps
		if (enabled) matcher?.onContentFrameRate(fps)
	}

	private fun display(): Display? = manager?.getDisplay(Display.DEFAULT_DISPLAY)

	private fun matchPreference(): Int =
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			manager?.matchContentFrameRateUserPreference ?: DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS
		} else {
			DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS
		}

	private fun supportedModes(): List<PanelMode> =
		display()?.supportedModes?.map(::infoOf).orEmpty()

	private fun activeMode(): PanelMode? = display()?.mode?.let(::infoOf)

	private fun infoOf(mode: Display.Mode): PanelMode =
		PanelMode(mode.physicalWidth, mode.physicalHeight, mode.refreshRate, mode.modeId)
}
