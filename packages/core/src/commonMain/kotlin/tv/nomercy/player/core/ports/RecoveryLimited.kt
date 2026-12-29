// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.player.RecoveryLimits

/** An engine that keeps some of the recovery limits itself. */
internal interface RecoveryLimited {
	fun useRecoveryLimits(limits: () -> RecoveryLimits)
}
