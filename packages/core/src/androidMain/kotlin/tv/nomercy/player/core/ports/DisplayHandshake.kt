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
import java.util.concurrent.atomic.AtomicInteger

// Owned by the backend. Fed the track's declared rate, decoded frames (for a
// stream that declares none) and the video surface; it asks that surface for
// the film's rate and reports mode changes so HDR decisions can be redone.
// Frames arrive on Media3's playback thread, the rest on the app thread: all
// state lives on the main looper, and a call from elsewhere is posted there.
internal class DisplayHandshake(
	context: Context,
	private val isTv: Boolean,
	private val targetFor: (Surface?, Window?) -> FrameRateTarget = ::AndroidFrameRateTarget,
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
	@Volatile
	var enabled: Boolean = true
		set(value) {
			field = value
			onMain {
				if (!enabled) {
					matcher?.clear()
				} else if (contentFps > 0f) {
					matcher?.onContentFrameRate(contentFps)
				}
			}
		}

	// Bumped on a new item so a frame posted for the last one is dropped.
	private val item: AtomicInteger = AtomicInteger()

	// Mirrors declaredByTrack || estimated, so the frame thread can skip a frame without a post.
	@Volatile
	private var settled: Boolean = false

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
		onMain {
			manager?.unregisterDisplayListener(listener)
			matcher?.clear()
			matcher = null
		}
	}

	// A new item: its rate is not known yet, and an estimate of the last one
	// would be wrong.
	fun newItem() {
		item.incrementAndGet()
		settled = false
		onMain {
			contentFps = 0f
			declaredByTrack = false
			estimated = false
			estimator.reset()
		}
	}

	// The selected video track. NO_VALUE (-1) leaves the estimate to the frames.
	fun onTrackFrameRate(fps: Float) {
		onMain {
			declaredByTrack = fps > 0f
			settled = declaredByTrack || estimated
			if (declaredByTrack) request(fps)
		}
	}

	fun onFrame(presentationTimeUs: Long) {
		if (!enabled || settled) return
		val forItem: Int = item.get()
		onMain {
			if (forItem == item.get()) estimate(presentationTimeUs)
		}
	}

	private fun estimate(presentationTimeUs: Long) {
		if (declaredByTrack || estimated) return
		estimator.onFrame(presentationTimeUs)
		val rate: Float = estimator.rate() ?: return
		estimated = true
		settled = true
		request(rate)
	}

	fun attach(
		surface: Surface?,
		window: Window?,
	) {
		onMain {
			matcher?.clear()
			matcher = null
			if (surface != null) {
				matcher =
					FrameRateMatcher(
						sdkInt = Build.VERSION.SDK_INT,
						isTv = isTv,
						supportedModes = ::supportedModes,
						activeMode = ::activeMode,
						target = targetFor(surface, window),
					)
				if (contentFps > 0f && enabled) matcher?.onContentFrameRate(contentFps)
			}
		}
	}

	fun clear() {
		onMain { matcher?.clear() }
	}

	private fun onMain(block: () -> Unit) {
		if (Looper.myLooper() === Looper.getMainLooper()) block() else main.post(block)
	}

	private fun request(fps: Float) {
		contentFps = fps
		if (enabled) matcher?.onContentFrameRate(fps)
	}

	private fun display(): Display? = manager?.getDisplay(Display.DEFAULT_DISPLAY)

	private fun supportedModes(): List<PanelMode> = display()?.supportedModes?.map(::infoOf).orEmpty()

	private fun activeMode(): PanelMode? = display()?.mode?.let(::infoOf)

	private fun infoOf(mode: Display.Mode): PanelMode =
		PanelMode(mode.physicalWidth, mode.physicalHeight, mode.refreshRate, mode.modeId)
}
