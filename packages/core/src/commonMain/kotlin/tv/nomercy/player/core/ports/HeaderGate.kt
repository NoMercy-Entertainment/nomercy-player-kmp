// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.concurrent.Volatile

// The older artwork hook belongs to the process, not to one player: the last list set up applies.
@Volatile
internal var artworkAllows: ((url: String) -> Boolean)? = null

/** Which headers one request of a media engine carries, given what its load carried. */
internal fun interface HeaderGate {
	fun headersFor(
		url: String,
		carried: Map<String, String>,
	): Map<String, String>
}
