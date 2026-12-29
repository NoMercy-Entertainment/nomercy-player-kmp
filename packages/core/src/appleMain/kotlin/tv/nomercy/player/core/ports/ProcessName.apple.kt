// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import platform.Foundation.NSBundle

// Apple needs no context to start, so there is no second process to name.
internal actual fun secondProcessName(): String? = null

internal actual fun appVersion(): String? =
	NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleVersion") as? String
