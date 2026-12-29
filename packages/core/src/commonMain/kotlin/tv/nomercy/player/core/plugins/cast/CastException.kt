// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError

/** A cast failure: [code] says which kind, the message is the reason. It never holds sign-in data. */
public class CastException(
	code: String,
	reason: String,
	cause: Throwable? = null,
) : PlayerError(code, ErrorScope.plugin("cast-sender"), message = reason, cause = cause)
