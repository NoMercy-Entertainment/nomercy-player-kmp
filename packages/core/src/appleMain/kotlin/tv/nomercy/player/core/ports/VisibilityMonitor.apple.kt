// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNotificationName
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import tv.nomercy.player.core.events.Subscription

public actual fun defaultVisibilityMonitor(): VisibilityMonitor = ApplicationVisibility

private object ApplicationVisibility : VisibilityMonitor {
	override fun isVisible(): Boolean =
		UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground

	override fun subscribe(fn: (Boolean) -> Unit): Subscription {
		val hidden = observe(UIApplicationDidEnterBackgroundNotification) { fn(false) }
		val shown = observe(UIApplicationWillEnterForegroundNotification) { fn(true) }
		return Subscription {
			hidden.dispose()
			shown.dispose()
		}
	}

	private fun observe(
		name: NSNotificationName,
		on: () -> Unit,
	): Subscription {
		val observer =
			NSNotificationCenter.defaultCenter.addObserverForName(name, null, NSOperationQueue.mainQueue) { on() }
		return Subscription { NSNotificationCenter.defaultCenter.removeObserver(observer) }
	}
}
