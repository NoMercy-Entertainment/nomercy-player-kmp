// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.CrossfadeCurve
import kotlin.jvm.JvmName
import kotlin.math.roundToLong

// The payloads of the music events. The keys are in the generated MusicEvents.

// Which engine is playing. Music swaps engines mid-session in a way video does
// not: a gapless local file and a streamed track can want different ones.
public data class AudioBackendChange(
	val kind: String,
)

// One track fading into the next, and how long the overlap is.
//
// [from] is null on the first track of a session, which a visualiser reading it
// has to handle — there is nothing to fade out of.
public data class Crossfade(
	val from: PlaylistItem?,
	val to: PlaylistItem,
	val duration: Double,
) {
	/** The length in seconds, the same number on every platform. */
	public val durationSeconds: Double get() = duration

	override fun toString(): String = "Crossfade(from=$from, to=$to, duration=$duration, durationSeconds=$durationSeconds)"
}

public data class CrossfadeComplete(
	val item: PlaylistItem,
)

// [duration] in seconds (null: the configured one); [at] is the fade start in
// seconds on [NMMusicPlayer.audioClock] (null or past: now).
public data class CrossfadeOptions(
	val duration: Double? = null,
	val curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
	@get:Deprecated("Use startAt in seconds")
	val startAtMs: Long = 0L,
	val at: Double? = null,
) {
	internal val positionMs: Long = startAtMs

	/** Incoming position in seconds, at the engine's millisecond precision. */
	@get:JvmName("getStartAtSeconds")
	public val startAt: Double get() = positionMs / MILLIS_PER_SECOND

	@Deprecated("Use startAt in seconds")
	public fun getStartAt(): Long = positionMs

	public constructor(
		duration: Double? = null,
		curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
		startAt: Double,
		at: Double? = null,
	) : this(duration, curve, (startAt * MILLIS_PER_SECOND).roundToLong(), at)

	@Deprecated("Pass startAt as Double seconds")
	public constructor(
		startAt: Long,
		duration: Double? = null,
		curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
		at: Double? = null,
	) : this(duration = duration, curve = curve, startAtMs = startAt, at = at)
}

// Why a crossfade did not happen. Same shape as every other prevented event so
// a consumer handles them the same way.
public data class CrossfadePrevented(
	val reason: String?,
	val cause: Any? = null,
)
