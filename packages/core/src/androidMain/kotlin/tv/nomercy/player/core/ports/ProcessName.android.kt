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
import android.content.pm.PackageInfo
import android.os.Build
import java.io.File
import java.io.IOException

private const val COMMAND_LINE = "/proc/self/cmdline"

internal actual fun secondProcessName(): String? = secondProcessOf(processName())

internal actual fun appVersion(): String? {
	if (!PlatformEnvironment.isInstalled()) return null
	val app: Context = PlatformEnvironment.requireContext().androidContext
	val info: PackageInfo = app.packageManager.getPackageInfo(app.packageName, 0)
	// The update time changes with every install, also when the version number stays.
	return "${info.versionName}@${info.lastUpdateTime}"
}

private fun processName(): String? =
	if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
		Application.getProcessName()
	} else {
		commandLine()
	}

// Null: the system does not say, and the message then names both known causes.
private fun commandLine(): String? =
	try {
		File(COMMAND_LINE).readText().substringBefore('\u0000')
	} catch (_: IOException) {
		null
	}
