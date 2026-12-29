// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.app.Activity
import android.app.Application
import android.os.Bundle
import tv.nomercy.player.core.events.Subscription
import java.util.concurrent.CopyOnWriteArrayList

public actual fun defaultVisibilityMonitor(): VisibilityMonitor = ApplicationVisibility

// Counts started activities. A process that never had one (a bare service) reads as visible.
internal object ApplicationVisibility : VisibilityMonitor, Application.ActivityLifecycleCallbacks {
	private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
	private var startedCount = 0

	@Volatile private var isShown = true

	override fun isVisible(): Boolean = isShown

	override fun subscribe(fn: (Boolean) -> Unit): Subscription {
		listeners.add(fn)
		return Subscription { listeners.remove(fn) }
	}

	override fun onActivityStarted(activity: Activity) {
		startedCount += 1
		tell(true)
	}

	// A rotation stops and starts the same screen, so it is not hidden.
	override fun onActivityStopped(activity: Activity) {
		if (startedCount > 0) startedCount -= 1
		if (startedCount == 0 && !activity.isChangingConfigurations) tell(false)
	}

	private fun tell(isNowShown: Boolean) {
		if (isShown == isNowShown) return
		isShown = isNowShown
		for (listener in listeners) listener(isNowShown)
	}

	override fun onActivityCreated(
		activity: Activity,
		savedInstanceState: Bundle?,
	): Unit = Unit

	override fun onActivityResumed(activity: Activity): Unit = Unit

	override fun onActivityPaused(activity: Activity): Unit = Unit

	override fun onActivitySaveInstanceState(
		activity: Activity,
		outState: Bundle,
	): Unit = Unit

	override fun onActivityDestroyed(activity: Activity): Unit = Unit
}
