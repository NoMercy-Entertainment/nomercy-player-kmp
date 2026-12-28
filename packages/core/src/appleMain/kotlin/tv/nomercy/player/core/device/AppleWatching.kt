// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure

/** A larger step than this between two looks is a seek, so no picture was due in it. */
private const val LARGEST_STEP_SECONDS = 2.0

/** What an error of the Apple player says of itself. */
internal data class AppleError(
	val domain: String?,
	val code: Long,
	/** Zero: no server answered. */
	val httpStatus: Int = 0,
)

/** One look at the player. */
internal data class ApplePlaybackLook(
	val seconds: Double,
	val isPlaying: Boolean,
	val bufferedAheadSeconds: Double,
	/** Frames dropped since the source started. Null: nobody counts. */
	val droppedFrames: Int?,
	/** Zero: the source does not say. */
	val framesPerSecond: Double,
	val isObscured: Boolean,
)

/** Says what goes wrong while a source plays on an Apple player. */
internal class AppleWatching(
	private val emit: (event: String, payload: Any) -> Unit,
	private val pause: () -> Unit,
) {
	private val watch = PlaybackWatch()
	private val told: MutableSet<ReasonCode> = mutableSetOf()
	private var hasFailed: Boolean = false
	private var playedSeconds: Double = 0.0
	private var lastSeconds: Double? = null

	fun newItem() {
		watch.restart()
		told.clear()
		hasFailed = false
		playedSeconds = 0.0
		lastSeconds = null
	}

	fun take(
		look: ApplePlaybackLook,
		nowMs: Long,
	) {
		if (look.isObscured) return obscured()
		val reason: ReasonCode = watch.take(sampleOf(look, nowMs)) ?: return
		if (told.add(reason)) {
			// No source is named: the one that plays is meant.
			emit(CanonicalBackendEvent.SOURCE_MEASURED, MeasuredFailure("", reason, look.seconds))
		}
	}

	/** A failed item stays failed, so one item tells it one time. */
	fun failed(failure: EngineFailure) {
		if (hasFailed) return
		hasFailed = true
		emit(CanonicalBackendEvent.ERROR, failure)
	}

	fun mediaServicesReset() {
		emit(CanonicalBackendEvent.ERROR, EngineFailure("media services reset", 0, ReasonCode.ENGINE_FAILED))
	}

	// Apple blanks the picture and lets the sound run, and asks the app to stop.
	private fun obscured() {
		if (!told.add(ReasonCode.SCREEN_HDCP_MISSING)) return
		pause()
		emit(CanonicalBackendEvent.ERROR, EngineFailure("output obscured", 0, ReasonCode.SCREEN_HDCP_MISSING))
	}

	private fun sampleOf(
		look: ApplePlaybackLook,
		nowMs: Long,
	): PlaybackSample {
		val step: Double = look.seconds - (lastSeconds ?: look.seconds)
		if (step > 0 && step <= LARGEST_STEP_SECONDS) playedSeconds += step
		lastSeconds = look.seconds
		return PlaybackSample(look.seconds, nowMs, look.isPlaying, look.bufferedAheadSeconds, framesOf(look))
	}

	// Apple counts the dropped frames only; the shown ones follow from the rate and the time that played.
	private fun framesOf(look: ApplePlaybackLook): FrameCount? {
		val dropped: Int = look.droppedFrames ?: return null
		if (look.framesPerSecond <= 0) return null
		val due: Int = (playedSeconds * look.framesPerSecond).toInt()
		return FrameCount(maxOf(due - dropped, 1), dropped)
	}
}
