// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** The pictures a decoder opens when it lists one profile. */
internal data class ProfileMeaning(
	val names: Set<String>,
	val bitDepths: Set<Int>,
	val chroma: Set<Chroma> = setOf(Chroma.YUV420),
)
