// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException

/**
 * Waits out a segment that has been promised but not yet written.
 *
 * A live-transcode playlist lists the whole timeline while the encoder is still
 * working through it, so a 404 on a segment means "not yet", not "never". The
 * default policy gives that three tries inside about three seconds and then
 * fails playback — which is why an encoder starting cold, or catching up after
 * a seek, killed the stream on a file that was about to be perfectly playable.
 *
 * The web survives the same server for the same reason: hls.js does not retry a
 * 4xx either, and the backend's own fatal-network handler restarts loading
 * three times over seven seconds behind it. This is that handler's peer, one
 * layer lower, where Media3 puts the decision.
 *
 * Only 404 is treated this way, and only its schedule changes. Every other
 * error keeps the default's count and delay exactly.
 *
 * [allowPendingSegments] exists because "not yet" is a video idea. Music never
 * live-transcodes — every track is a direct-play static file — so a 404 there
 * always means "there is no such file", never "the encoder hasn't reached it".
 * Applying the video schedule anyway held a real, permanently-missing music
 * file's failure back for the full ~57 seconds (20 tries, 1s/2s/3s.../3s) before
 * the app ever heard about it — measured live, real phone, 2026-09-08: the bar
 * froze for almost a minute on a genuinely absent file before recovery could
 * even start. [tv.nomercy.player.core.ports.buildEngine] passes false for the
 * audio engine and leaves video's leniency exactly as it was.
 */
@OptIn(UnstableApi::class)
internal class PendingSegmentRetryPolicy(
	private val allowPendingSegments: Boolean = true,
	private val pieces: PieceState = PieceState(),
) : DefaultLoadErrorHandlingPolicy() {
	override fun isEligibleForFallback(exception: IOException): Boolean =
		when (exception) {
			is ParserException -> exception.dataType == C.DATA_TYPE_MANIFEST
			is HlsPlaylistTracker.PlaylistStuckException -> true
			else -> super.isEligibleForFallback(exception)
		}

	override fun getMinimumLoadableRetryCount(dataType: Int): Int =
		if (PendingSegment.appliesTo(dataType, allowPendingSegments)) {
			PENDING_SEGMENT_RETRIES
		} else {
			super.getMinimumLoadableRetryCount(dataType)
		}

	override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
		val error = loadErrorInfo.exception as? InvalidResponseCodeException
		return when {
			isPending(loadErrorInfo) -> waitFor(loadErrorInfo)
			isDefinite(error) -> C.TIME_UNSET
			// The raised count above is for pending segments alone. Everything else
			// is held to the default's own limit for its data type, so a genuinely
			// missing file still fails when it used to.
			loadErrorInfo.errorCount > super.getMinimumLoadableRetryCount(loadErrorInfo.mediaLoadData.dataType) ->
				C.TIME_UNSET
			else ->
				error?.let { SourceOutage.retryAfterMs(it.responseCode, it.headerFields) }
					?: super.getRetryDelayMsFor(loadErrorInfo)
		}
	}

	private fun isDefinite(error: InvalidResponseCodeException?): Boolean {
		val status: Int = error?.responseCode ?: return false
		if (SourceOutage.endsLoadAtOnce(status, loading = !pieces.canPlay)) return true
		val code: Int = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
		return SourceOutage.retryLimitFor(code, status, sawConnectionFailure = false) == SourceOutage.NO_RETRIES
	}

	// A pending segment stays on its track. A refusal goes back to the player.
	override fun getFallbackSelectionFor(
		fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
		loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
	): LoadErrorHandlingPolicy.FallbackSelection? =
		if (isDefinite(loadErrorInfo.exception as? InvalidResponseCodeException)) {
			null
		} else {
			super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
		}

	private fun waitFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
		val source = pieces.now()
		// Only a piece of a playlist has a track format; without one it is the whole file that is missing.
		val opensWholeFile = !pieces.canPlay && !source.isMadeNow && info.mediaLoadData.trackFormat == null
		if (opensWholeFile) return C.TIME_UNSET
		val wait = PendingSegment.waitMs(source, info.errorCount, info.loadEventInfo.loadDurationMs)
		if (wait == C.TIME_UNSET) {
			pieces.lose(info.mediaLoadData)
			if (pieces.deferTail()) return RETRY_CAP_MS
		}
		return wait
	}

	private fun isPending(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Boolean {
		val error: InvalidResponseCodeException =
			loadErrorInfo.exception as? InvalidResponseCodeException
				?: return false
		return PendingSegment.isPending(loadErrorInfo.mediaLoadData.dataType, error.responseCode, allowPendingSegments)
	}
}

/**
 * Which 404 means "not written yet" and which means "there is no such item".
 *
 * A live-transcode SEGMENT that answers 404 is a promise the encoder has not
 * reached, and waiting a minute for it is right. The PLAYLIST answering 404 is
 * the server saying it has no media for this item at all, and that answer will
 * not change — but the wait applied to both, so an episode nobody had encoded
 * held the viewer on a spinner for the full minute before failing. The rule:
 * an unencoded item fails with the 404 and the queue skips to the next one.
 *
 * [allowPendingSegments] narrows it further, for the engine that never has a
 * live-transcode concept in the first place — see [PendingSegmentRetryPolicy]'s
 * own doc.
 *
 * Split out of the policy so the rule can be checked without a device:
 * [androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo]
 * cannot be built on a host JVM, which is how a retry schedule ends up
 * unverified and one media type quietly inherits the other's patience.
 */
internal object PendingSegment {
	/** Only media segments wait, and only where waiting can mean anything. */
	fun appliesTo(
		dataType: Int,
		allowPendingSegments: Boolean = true,
	): Boolean = allowPendingSegments && dataType == C.DATA_TYPE_MEDIA

	fun isPending(
		dataType: Int,
		responseCode: Int,
		allowPendingSegments: Boolean = true,
	): Boolean = appliesTo(dataType, allowPendingSegments) && (responseCode == NOT_THERE || responseCode == GONE)

	/** How long before the next try. [C.TIME_UNSET]: give the piece up. */
	fun waitMs(
		now: SourceNow,
		errorCount: Int,
		elapsedMs: Long,
	): Long {
		val isOver: Boolean =
			if (now.isMadeNow) elapsedMs >= now.waitSeconds * MILLIS else errorCount > FINISHED_RETRIES
		return if (isOver) C.TIME_UNSET else (errorCount * RETRY_STEP_MS).coerceAtMost(RETRY_CAP_MS)
	}

	private const val NOT_THERE = 404
	private const val GONE = 410
	private const val MILLIS = 1_000L
	private const val FINISHED_RETRIES = 1
}

/** What the source in one engine is, and the piece it lost. Read on the engine's playback thread. */
internal class PieceState {
	@Volatile var canPlay: Boolean = false

	@Volatile var source: SourceNow = SourceNow()

	/** A playlist that still grows. */
	@Volatile var isGrowing: Boolean = false

	@Volatile var lost: LostPiece? = null

	@Volatile private var position = 0.0

	@Volatile private var buffered = 0.0

	@Volatile private var duration = 0.0

	@Volatile private var deferred: LostPiece? = null
	private var announced: LostPiece? = null

	fun progress(
		now: Double,
		held: Double,
		length: Double,
	) {
		position = now
		buffered = held
		duration = length
	}

	fun canPlayUntil(piece: LostPiece): Boolean {
		val endsSource = duration > 0.0 && piece.endSeconds >= duration
		return endsSource && minOf(buffered, piece.startSeconds) > position
	}

	// A terminal Media3 error discards the playable buffer. Let the bridge pause at its end.
	fun deferTail(): Boolean {
		val piece = lost ?: return false
		if (!canPlayUntil(piece)) return false
		deferred = piece
		return true
	}

	fun takeDeferred(): LostPiece? {
		val piece = deferred?.takeUnless { it == announced } ?: return null
		announced = piece
		return piece
	}

	fun newSource(next: SourceNow) {
		source = next
		canPlay = false
		isGrowing = false
		lost = null
		progress(0.0, 0.0, 0.0)
		deferred = null
		announced = null
	}

	fun now(): SourceNow = if (isGrowing) source.copy(isMadeNow = true) else source

	// A side-loaded subtitle is no piece of the picture or the sound.
	fun lose(load: MediaLoadData) {
		lost = null
		if (load.trackType == C.TRACK_TYPE_TEXT) return
		if (load.mediaStartTimeMs == C.TIME_UNSET || load.mediaEndTimeMs == C.TIME_UNSET) return
		lost = LostPiece(load.mediaStartTimeMs / MILLIS_PER_SECOND, load.mediaEndTimeMs / MILLIS_PER_SECOND)
	}
}

// The line limit ends the wait, not the count.
private const val PENDING_SEGMENT_RETRIES = Int.MAX_VALUE
private const val MILLIS_PER_SECOND = 1_000.0
private const val RETRY_STEP_MS = 1_000L
private const val RETRY_CAP_MS = 3_000L
