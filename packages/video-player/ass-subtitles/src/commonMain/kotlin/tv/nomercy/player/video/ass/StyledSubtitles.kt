// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

private val STYLED_FORMATS = setOf("ass", "ssa")

// The server can omit the format, so the sidecar's extension counts too.
internal fun isStyledSubtitle(
	format: String?,
	url: String?,
): Boolean {
	val extension = url?.substringBefore('?')?.substringBefore('#')?.substringAfterLast('.')
	return format?.lowercase() in STYLED_FORMATS || extension?.lowercase() in STYLED_FORMATS
}
