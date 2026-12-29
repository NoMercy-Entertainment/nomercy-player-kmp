// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Data this far ahead of the playhead means that the network is not the cause. */
private const val DATA_AHEAD_SECONDS = 2.0

private const val MILLIS_PER_SECOND = 1_000L

/** A position that moves this much more or less than the clock between two looks was moved, not played. */
private const val JUMP_SECONDS = 2.0

/** When a source that plays badly counts as a failure. */
public data class PlaybackWatchLimits(
	/** Seconds of playback without one frame, or without sound, before it counts. */
	val emptySeconds: Double = 5.0,
	/** Seconds the clock stands still while data is there. */
	val frozenSeconds: Double = 10.0,
	/** Seconds of playback in one count of dropped frames. */
	val frameWindowSeconds: Double = 5.0,
	/** Share of dropped frames that a viewer sees as stutter. */
	val droppedFrameShare: Double = 0.15,
	/** Counts in a row above that share; one bad moment is no verdict. */
	val droppedWindows: Int = 2,
)

/** Frames since the source started. */
public data class FrameCount(
	/** Frames that came out. Null: nobody counts them. */
	val presented: Int?,
	val dropped: Int,
	/** Frames the time played asks for, to judge stutter where [presented] is null. Never a measurement. */
	val due: Int? = null,
)

/** One look at the player. */
public data class PlaybackSample(
	/** Position in the source. */
	val seconds: Double,
	/** A clock that only goes forward. */
	val nowMs: Long,
	/** False when paused, seeking, hidden or fast: nothing is measured then. */
	val isWatchable: Boolean,
	val bufferedAheadSeconds: Double,
	/** Null: the source has no picture, or nobody counts. */
	val frames: FrameCount? = null,
	/** Pieces of sound since the source started. Null: the source has no sound, or nobody counts. */
	val soundBuffers: Int? = null,
	/** Whether a picture came out, for an engine that sees that without counting frames. Null: nobody sees. */
	val hasPicture: Boolean? = null,
)

/** What came out of a source long enough to show that the device can play it. */
internal data class PlaybackProof(
	val picture: Boolean,
	val sound: Boolean,
)

/** Sees from samples of the player when a source does not come out as it should. */
public class PlaybackWatch(
	private val limits: PlaybackWatchLimits = PlaybackWatchLimits(),
) {
	private var first: PlaybackSample? = null
	private var last: PlaybackSample? = null
	private var blank: PlaybackSample? = null
	private var moved: PlaybackSample? = null
	private var window: PlaybackSample? = null
	private var droppedWindows: Int = 0
	private var hasProven: Boolean = false

	/** True when what [take] just told was wrong from the first second of the source. */
	internal var isFromStart: Boolean = false
		private set

	/** Another source plays, or the same one from another place. */
	public fun restart() {
		hasProven = false
		first = null
		last = null
		blank = null
		moved = null
		window = null
		droppedWindows = 0
	}

	/** The reason this source fails, or null while nothing is wrong. */
	public fun take(sample: PlaybackSample): ReasonCode? {
		if (!sample.isWatchable) {
			restart()
			return null
		}
		if (hasJumped(sample)) restart()
		last = sample
		val start: PlaybackSample = first ?: sample.also { first = it }
		val lastMove: PlaybackSample = lastMoveAt(sample)
		val isBlackLongEnough: Boolean = isBlankLongEnough(sample)
		val isSilentLongEnough: Boolean = sample.seconds - start.seconds >= limits.emptySeconds
		val reason: ReasonCode? =
			when {
				isFrozen(sample, lastMove) -> ReasonCode.MEASURED_DECODE_ERROR
				isBlackLongEnough -> ReasonCode.MEASURED_BLACK_PICTURE
				isSilentLongEnough && sample.soundBuffers == 0 -> ReasonCode.MEASURED_NO_SOUND
				isStuttering(sample) -> ReasonCode.MEASURED_DROPPED_FRAMES
				else -> null
			}
		isFromStart = reason != null && isWrongFromStart(reason, sample)
		return reason
	}

	// A picture or sound that is still zero never came. Stutter counts from the first frame of the source.
	private fun isWrongFromStart(
		reason: ReasonCode,
		sample: PlaybackSample,
	): Boolean =
		when (reason) {
			ReasonCode.MEASURED_BLACK_PICTURE, ReasonCode.MEASURED_NO_SOUND -> true
			ReasonCode.MEASURED_DROPPED_FRAMES ->
				droppedShare(FrameCount(0, 0), sample.frames) > limits.droppedFrameShare
			else -> false
		}

	/** One time per start, after stutter had its chance to show: what [sample] proves, or null. */
	internal fun proof(sample: PlaybackSample): PlaybackProof? {
		val start: PlaybackSample = first ?: return null
		val longEnough: Double = limits.frameWindowSeconds * (limits.droppedWindows + 1)
		val isTooSoon: Boolean = sample.seconds - start.seconds < longEnough
		val isSmooth: Boolean = droppedWindows == 0
		val proof = PlaybackProof(pictureOf(sample) == true, (sample.soundBuffers ?: 0) > 0)
		val isProof: Boolean = !hasProven && isSmooth && (proof.picture || proof.sound)
		if (isTooSoon || !isProof) return null
		hasProven = true
		return proof
	}

	// A seek is not playback: the seconds it skips say nothing of the picture or the sound.
	private fun hasJumped(sample: PlaybackSample): Boolean {
		val before: PlaybackSample = last ?: return false
		val clock: Double = (sample.nowMs - before.nowMs).toDouble() / MILLIS_PER_SECOND
		val played: Double = sample.seconds - before.seconds
		return played > clock + JUMP_SECONDS || played < -JUMP_SECONDS
	}

	// Counted from the first look without a picture: before it, nobody could say.
	private fun isBlankLongEnough(sample: PlaybackSample): Boolean {
		if (pictureOf(sample) != false) {
			blank = null
			return false
		}
		val since: PlaybackSample = blank ?: sample.also { blank = it }
		return sample.seconds - since.seconds >= limits.emptySeconds
	}

	/** Waiting for data is not standing still. */
	private fun lastMoveAt(sample: PlaybackSample): PlaybackSample {
		val isWaitingForData: Boolean = sample.bufferedAheadSeconds < DATA_AHEAD_SECONDS
		return moved?.takeIf { it.seconds == sample.seconds && !isWaitingForData } ?: sample.also { moved = it }
	}

	private fun isFrozen(
		sample: PlaybackSample,
		lastMove: PlaybackSample,
	): Boolean = sample.nowMs - lastMove.nowMs >= limits.frozenSeconds * MILLIS_PER_SECOND

	private fun isStuttering(sample: PlaybackSample): Boolean {
		val start: PlaybackSample = window ?: sample.also { window = it }
		if (sample.seconds - start.seconds < limits.frameWindowSeconds) return false
		window = sample
		droppedWindows = if (droppedShare(start.frames, sample.frames) > limits.droppedFrameShare) droppedWindows + 1 else 0
		return droppedWindows >= limits.droppedWindows
	}

	private fun droppedShare(
		before: FrameCount?,
		after: FrameCount?,
	): Double {
		if (before == null || after == null) return 0.0
		val dropped: Int = after.dropped - before.dropped
		val total: Int = allFramesOf(after) - allFramesOf(before)
		return if (total > 0) dropped.toDouble() / total else 0.0
	}

	private fun allFramesOf(count: FrameCount): Int = count.presented?.plus(count.dropped) ?: count.due ?: 0

	// Null: nobody can say.
	private fun pictureOf(sample: PlaybackSample): Boolean? = sample.hasPicture ?: sample.frames?.presented?.let { it > 0 }
}
