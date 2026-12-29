// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

// No engine here puts its request on a thrown failure.
internal actual fun carriesRequest(cause: Throwable): Boolean = false

// Kotlin/Native cannot set where a throwable was thrown, so the lines travel as words.
internal actual fun keepStack(
	from: Throwable,
	to: Throwable,
): String = framesOf(from)
