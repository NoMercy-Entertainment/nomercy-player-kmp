// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

/** The kind of a track in the receiver's list. */
public enum class CastTrackType { AUDIO, TEXT }

/** One track of the receiver's media. A load gives a file's [url] and [contentType], Google's `trackContent*`. */
public data class CastTrack(
	val id: Long,
	val type: CastTrackType,
	val language: String? = null,
	val name: String? = null,
	val url: String? = null,
	val contentType: String? = null,
)

/**
 * What the receiver is set to, as its status says it. A null is "not said".
 * [tracks] empty means the media has none.
 */
public data class CastReceiverSettings(
	/** 0..1. */
	val volume: Double? = null,
	val muted: Boolean? = null,
	val playbackRate: Double? = null,
	val tracks: List<CastTrack>? = null,
	val activeTrackIds: List<Long> = emptyList(),
)
