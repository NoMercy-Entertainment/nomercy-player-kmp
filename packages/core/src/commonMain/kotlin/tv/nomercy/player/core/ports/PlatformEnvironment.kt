// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ERROR_FACTS
import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.errors.StateError
import tv.nomercy.player.core.errors.stateError
import kotlin.concurrent.Volatile

// Where the captured PlatformContext lives, so a port that needs one can ask
// instead of a consumer having to thread it through the API.
//
// On Android an androidx.startup initializer installs it before any player
// code runs, which is why setting up a player on Android takes no context
// argument. Platforms without a context never install and never ask.
//
// Volatile rather than a lock: this is written once at process start and read
// many times afterwards, so the only guarantee needed is that the write is
// visible to every thread that reads it.
public object PlatformEnvironment {
	@Volatile
	private var context: PlatformContext? = null

	public fun install(context: PlatformContext) {
		this.context = context
	}

	// Fails with the fix rather than with a null.
	public fun requireContext(): PlatformContext = context ?: throw contextMissing(secondProcessName())

	public fun isInstalled(): Boolean = context != null

	internal fun reset() {
		context = null
	}
}

/** The version of the app that plays, or null where the platform does not say. */
internal expect fun appVersion(): String?

/** The name of this process when the platform can tell that it is not the main one. */
internal expect fun secondProcessName(): String?

// android:process=":name" gives "package:name". A process named in full carries no mark and counts as unknown.
internal fun secondProcessOf(name: String?): String? = name?.takeIf { ':' in it }

internal fun contextMissing(processName: String?): StateError {
	val cause: String =
		if (processName == null) {
			"Known causes: androidx.startup is disabled, or this is a second process (android:process), " +
				"where it does not run."
		} else {
			"This is the second process $processName. androidx.startup runs only in the main process."
		}
	return stateError(
		CoreErrorCodes.PLATFORM_CONTEXT_MISSING,
		"The Android application context is missing. $cause " +
			"Call PlatformEnvironment.install(PlatformContext(applicationContext)) before building a player.",
		mapOf(ERROR_FACTS to ErrorFacts(part = Part.ENGINE, processName = processName)),
	)
}
