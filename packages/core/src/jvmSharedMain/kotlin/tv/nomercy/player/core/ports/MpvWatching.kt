// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlaybackSample
import tv.nomercy.player.core.device.PlaybackWatch
import tv.nomercy.player.core.device.PlayedPicture
import tv.nomercy.player.core.device.ReasonCode

/** Says what goes wrong while a source plays on mpv, from the properties of the playing handle. */
internal class MpvWatching(
	private val property: (name: String) -> String?,
	/** Whether a picture of this file was drawn. False without a view, so nobody saw one. */
	private val hasDrawn: () -> Boolean = { false },
	private val emit: (event: String, payload: Any) -> Unit,
) {
	private val watch = PlaybackWatch()
	private val picture = PlayedPicture()
	private val told: MutableSet<ReasonCode> = mutableSetOf()

	@Synchronized
	fun newSource() {
		watch.restart()
		picture.restart()
		told.clear()
	}

	@Synchronized
	fun look(nowMs: Long) {
		val seconds: Double = number("time-pos") ?: return
		val sample: PlaybackSample = sampleAt(seconds, nowMs)
		val reason: ReasonCode? = watch.take(sample)
		if (reason == null) {
			watch.proof(sample)?.let { proof -> emit(CanonicalBackendEvent.SOURCE_PLAYED, proof) }
		} else if (told.add(reason)) {
			// No source is named: the one that plays is meant.
			val failure = MeasuredFailure("", reason, seconds, isFromStart = watch.isFromStart)
			emit(CanonicalBackendEvent.SOURCE_MEASURED, failure)
		}
	}

	private fun sampleAt(
		seconds: Double,
		nowMs: Long,
	): PlaybackSample {
		val isStanding: Boolean = STANDING.any { property(it) == YES }
		val isAtNormalSpeed: Boolean = (number("speed") ?: 1.0) == 1.0
		return PlaybackSample(
			seconds = seconds,
			nowMs = nowMs,
			isWatchable = !isStanding && isAtNormalSpeed,
			bufferedAheadSeconds = number("demuxer-cache-duration") ?: 0.0,
			frames = picture.frames(seconds, droppedFrames(), number("container-fps") ?: 0.0),
			// Black is judged by MpvPictureWatch, so a picture not yet drawn is "not known" here.
			hasPicture = if (hasDrawn()) true else null,
		)
	}

	// The decoder and the screen each count the frames they let go.
	private fun droppedFrames(): Int? {
		val counts: List<Int> = DROP_COUNTS.mapNotNull { property(it)?.toIntOrNull() }
		if (counts.isEmpty()) return null
		val dropped = counts.sum()
		emit(CanonicalBackendEvent.DROPPED_FRAMES, dropped)
		return dropped
	}

	private fun number(name: String): Double? = property(name)?.toDoubleOrNull()

	private companion object {
		const val YES: String = "yes"
		val STANDING: List<String> = listOf("pause", "seeking", "eof-reached")
		val DROP_COUNTS: List<String> = listOf("decoder-frame-drop-count", "frame-drop-count")
	}
}

/** A load failure alone says nothing about the network. */
internal fun reasonOfMpvError(error: Int): ReasonCode =
	when (error) {
		MPV_UNKNOWN_FORMAT -> ReasonCode.CONTAINER_UNSUPPORTED
		MPV_NOTHING_TO_PLAY -> ReasonCode.SOURCE_CORRUPT
		MPV_AUDIO_OUTPUT_FAILED, MPV_VIDEO_OUTPUT_FAILED, MPV_UNSUPPORTED -> ReasonCode.ENGINE_FAILED
		else -> ReasonCode.UNEXPLAINED_ERROR
	}

/** Which part the error that ended a file blames. Null: mpv does not tell. */
internal fun partOfMpvError(error: Int): Part? =
	when (error) {
		MPV_UNKNOWN_FORMAT, MPV_NOTHING_TO_PLAY -> Part.CONTAINER
		MPV_AUDIO_OUTPUT_FAILED -> Part.SOUND_OUTPUT
		MPV_VIDEO_OUTPUT_FAILED -> Part.SCREEN
		else -> null
	}

// mpv_error numbers from client.h.
private const val MPV_AUDIO_OUTPUT_FAILED: Int = -14
private const val MPV_VIDEO_OUTPUT_FAILED: Int = -15
private const val MPV_NOTHING_TO_PLAY: Int = -16
private const val MPV_UNKNOWN_FORMAT: Int = -17
private const val MPV_UNSUPPORTED: Int = -18
