// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Handler
import android.os.Looper
import android.view.View
import java.lang.ref.WeakReference

// Keeps the screen on while the playback policy holds the lock, through
// View.keepScreenOn on the view that draws the film. No Activity window flag,
// and no deprecated screen-bright wake lock.
//
// The surface registers its view with attach. A lock taken before any view
// exists applies as soon as one attaches.
public class AndroidScreenWakeLock : WakeLock {
	private val main: Handler = Handler(Looper.getMainLooper())

	@Volatile
	private var held: Boolean = false

	@Volatile
	private var view: WeakReference<View>? = null

	public fun attach(playbackView: View) {
		view = WeakReference(playbackView)
		apply(playbackView, held)
	}

	public fun detach(playbackView: View) {
		if (view?.get() === playbackView) view = null
		apply(playbackView, false)
	}

	override suspend fun acquire() {
		held = true
		view?.get()?.let { apply(it, true) }
	}

	override suspend fun release() {
		held = false
		view?.get()?.let { apply(it, false) }
	}

	override fun isHeld(): Boolean = held

	override fun isSupported(): Boolean = true

	public companion object {
		// The default platform and the video surface meet on this one instance.
		public val shared: AndroidScreenWakeLock by lazy { AndroidScreenWakeLock() }
	}

	// View state is main-thread state; the policy calls from its own scope.
	private fun apply(
		target: View,
		keepOn: Boolean,
	) {
		main.post { target.keepScreenOn = keepOn }
	}
}
