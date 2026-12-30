// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.media.QualityDescriptor

// The payloads only a video player has. Everything else a video player emits is
// a core event with a core payload, which is the point of the split: the video
// library adds a surface, it does not restate one.

// How the picture is fitted to the surface it is drawn on.
//
// The web's four, with the web's tokens, in the web's cycle order. One of them
// was called UniformFill here and carried the token "uniformFill", which is the
// Compose name for the same fitting — cover-crop, aspect preserved — and not the
// name the contract uses. A consumer moving code from the browser wrote
// 'exactfit' and got an exception from fromToken telling it the token was
// unknown, on a value the player supports.
//
// The order is the cycle order too, because cycleAspectRatio walks the entries
// and the web walks ['uniform', 'fill', 'exactfit', 'none']. Pressing A twice on
// one player and twice on the other has to land on the same picture.
public enum class Stretching(
	public val token: String,
) {
	Uniform("uniform"),
	Fill("fill"),
	ExactFit("exactfit"),
	None("none"),
	;

	public companion object {
		public fun fromToken(token: String): Stretching =
			entries.firstOrNull { it.token == token }
				?: throw IllegalArgumentException("unknown Stretching token: $token")
	}
}

public data class AspectRatioChange(
	val value: Stretching,
)

// One selectable audio track. Descriptor-keyed rather than index-keyed: an
// engine reorders its track list between loads and an index taken before a
// reload points at something else afterwards.
public data class AudioTrack(
	val id: String,
	val language: String? = null,
	val label: String? = null,
	val channels: Int? = null,
	val codec: String? = null,
)

public data class AudioTracksChange(
	val tracks: List<AudioTrack>,
)

// The ladder, using core's QualityDescriptor rather than a second type that
// means the same thing. Two identity types for one rendition is how a menu and
// a backend end up disagreeing about which rung is selected.
public data class LevelsChange(
	val levels: List<QualityDescriptor>,
)

// The requested rung, or null for automatic. Null rather than a sentinel number
// so "let ABR decide" cannot be confused with a real level.
public data class QualityRequest(
	val level: Int?,
)

// A message for the viewer, and how long to leave it up. Null ms means the
// consumer decides.
public data class DisplayMessage(
	val text: String,
	val ms: Double? = null,
)

// Where the picture actually sits inside its surface, in pixels. Null when
// nothing is rendered yet, which a chrome positioning an overlay has to handle.
public data class VideoRect(
	val x: Double,
	val y: Double,
	val width: Double,
	val height: Double,
)

public data class VideoRectChange(
	val rect: VideoRect?,
)

// A named region of an item — an intro, a recap, credits — and what to offer
// the viewer when the playhead reaches it.
public data class SegmentOptions(
	val startSec: Double,
	val endSec: Double,
	val onEnd: SegmentEndBehaviour = SegmentEndBehaviour.Advance,
)

public data class SegmentBoundary(
	val id: String,
	val kind: String,
	val startTime: Double,
	val endTime: Double,
	val label: String? = null,
)

// What happens when the playhead reaches the end of a segment window.
//
// On the call rather than on SegmentBoundary: the boundary is what the item has
// — an intro, a recap, a credits roll — and it is the same marker whether a
// caller is previewing it on a loop or playing straight through it.
public enum class SegmentEndBehaviour(
	public val token: String,
) {
	// Seek back to the start and keep watching. The window stays open, so it
	// repeats until something clears it.
	Loop("loop"),

	// Pause on the last frame of the window.
	Hold("hold"),

	// Say so and let playback carry on.
	Advance("advance"),
	;

	public companion object {
		public fun fromToken(token: String): SegmentEndBehaviour =
			entries.firstOrNull { it.token == token }
				?: throw IllegalArgumentException("unknown SegmentEndBehaviour token: $token")
	}
}

/** Null: the item has no preview images now. */
public data class PreviewsChange(
	val url: String?,
)

/** A live stream started or stopped being live. */
public data class LiveChange(
	val live: Boolean,
)

// Fullscreen, picture-in-picture and theater all answer the same question, so
// they share a payload rather than each having a one-field class.
public data class ViewModeChange(
	val active: Boolean,
)
