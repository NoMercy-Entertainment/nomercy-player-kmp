// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.app.Application
import android.content.Context

/** androidx.startup runs in the main process only, so a Context an app hands over has to do as well. */
public fun captureApplicationContext(context: Context) {
	if (PlatformEnvironment.isInstalled()) return
	val application: Context = context.applicationContext ?: return
	PlatformEnvironment.install(PlatformContext(application))
	// Registered once, with the install, so the count of started screens is right.
	(application as? Application)?.registerActivityLifecycleCallbacks(ApplicationVisibility)
}
