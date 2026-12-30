// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

public fun interface CastSignIn {
	public suspend fun signIn(
		credentials: CastCredentials,
		load: GoogleCastLoad?,
	): Boolean
}
