// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.plugins.audio

/** The failures of the visualizer. */
public object VisualizationErrorCodes {
	/** A renderer could not draw. */
	public const val RENDER_FAILED: String = "visualization:render/failed"

	/** Every code of this object. */
	public val all: Set<String> = setOf(RENDER_FAILED)
}
