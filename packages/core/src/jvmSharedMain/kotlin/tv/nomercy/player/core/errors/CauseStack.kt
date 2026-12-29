// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

internal actual fun keepStack(
	from: Throwable,
	to: Throwable,
): String {
	to.stackTrace = from.stackTrace
	return ""
}
