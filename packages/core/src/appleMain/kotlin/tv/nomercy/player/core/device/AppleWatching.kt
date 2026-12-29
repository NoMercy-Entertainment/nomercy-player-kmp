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

/** What an error of the Apple player says of itself. */
internal data class AppleError(
	val domain: String?,
	val code: Long,
	/** Zero: no server answered. */
	val httpStatus: Int = 0,
	val text: String? = null,
	/** Domain and code of the error under this one. */
	val underlying: String? = null,
	val mediaType: String? = null,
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
	/** Whether the item gave a picture since it started. Null: nobody can see. */
	val hasPicture: Boolean? = null,
	/** The app is in the background, so nothing that is measured now says anything of the source. */
	val isHidden: Boolean = false,
)

/** Says what goes wrong while a source plays on an Apple player. */
internal class AppleWatching(
	private val emit: (event: String, payload: Any) -> Unit,
	private val pause: () -> Unit,
) {
	private val watch = PlaybackWatch()
	private val told: MutableSet<ReasonCode> = mutableSetOf()
	var hasFailed: Boolean = false
		private set
	private val picture = PlayedPicture()

	fun newItem() {
		watch.restart()
		picture.restart()
		told.clear()
		hasFailed = false
	}

	fun take(
		look: ApplePlaybackLook,
		nowMs: Long,
	) {
		if (look.isObscured) return obscured()
		val sample: PlaybackSample = sampleOf(look, nowMs)
		val reason: ReasonCode? = watch.take(sample)
		if (reason == null) {
			watch.proof(sample)?.let { proof -> emit(CanonicalBackendEvent.SOURCE_PLAYED, proof) }
		} else if (told.add(reason)) {
			// No source is named: the one that plays is meant.
			val failure = MeasuredFailure("", reason, look.seconds, isFromStart = watch.isFromStart)
			emit(CanonicalBackendEvent.SOURCE_MEASURED, failure)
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
	): PlaybackSample =
		PlaybackSample(
			seconds = look.seconds,
			nowMs = nowMs,
			isWatchable = look.isPlaying && !look.isHidden,
			bufferedAheadSeconds = look.bufferedAheadSeconds,
			frames = picture.frames(look.seconds, look.droppedFrames, look.framesPerSecond),
			hasPicture = look.hasPicture,
		)
}
