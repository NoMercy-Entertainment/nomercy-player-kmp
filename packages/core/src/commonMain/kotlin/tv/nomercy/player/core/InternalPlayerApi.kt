// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core

/**
 * The player's own wiring, public only because its libraries live in other modules.
 * It may change in any release; web has no counterpart.
 */
@RequiresOptIn(
	level = RequiresOptIn.Level.WARNING,
	message = "The player's internal wiring. It may change in any release.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
public annotation class InternalPlayerApi
