// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

public data class AudioTrackDescriptor(
	val id: String,
	val language: String? = null,
	val label: String? = null,
	val channels: Int? = null,
	val codec: String? = null,
)
