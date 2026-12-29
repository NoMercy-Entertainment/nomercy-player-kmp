// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.media3.common.Format

/** What the engine knows at the moment it fails. */
internal data class FailureMoment(
	val format: Format?,
	val sourceId: String?,
	val atSeconds: Double,
	/** The decoder that was running; an exception that names its own goes before it. */
	val decoder: String?,
	val tried: List<String> = emptyList(),
)
