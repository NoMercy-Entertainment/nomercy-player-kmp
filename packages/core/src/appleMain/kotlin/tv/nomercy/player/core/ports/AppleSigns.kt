// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVMediaTypeAudio
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorTimedOut
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.badVideoData
import tv.nomercy.player.core.device.decoder
import tv.nomercy.player.core.net.HttpStatus

/** One line of an item's error log. */
internal data class AppleLogEntry(
	val domain: String?,
	val code: Long,
	val comment: String?,
)

/** AVPlayer skips a piece with one of these answers and only says so in the log. */
private val GONE_STATUSES = setOf(HttpStatus.NOT_FOUND, HttpStatus.GONE)

internal fun AppleLogEntry.status(): Int {
	val gone = GONE_STATUSES.firstOrNull { "HTTP $it" in comment.orEmpty() }
	return gone ?: code.toInt()
}

private val UNREACHED_CODES: Set<Long> =
	setOf(
		NSURLErrorTimedOut,
		NSURLErrorCannotFindHost,
		NSURLErrorCannotConnectToHost,
		NSURLErrorNetworkConnectionLost,
		NSURLErrorNotConnectedToInternet,
	)

/** What the error log of an item shows that no status of the item says. */
internal class AppleSigns {
	private var heard = 0
	private var answeredPast = 0
	private var loadedUpTo = 0.0

	private var growing = false
	private var longest = 0.0
	private var refused = false
	private var checked = 0
	private var pending: Damage? = null

	fun restart(isGrowing: Boolean = false) {
		heard = 0
		answeredPast = 0
		loadedUpTo = 0.0
		growing = isGrowing
		longest = 0.0
		refused = false
		checked = 0
		pending = null
	}

	fun live() {
		growing = true
	}

	fun length(seconds: Double) {
		if (!seconds.isFinite() || seconds <= 0.0) return
		longest = maxOf(longest, seconds)
	}

	fun missingEnd(
		position: Double,
		duration: Double = 0.0,
	): Boolean {
		val expected = if (refused) longest else duration
		return !growing && endsShort(position, expected)
	}

	fun restartedAfterDamage(
		position: Double,
		error: AppleError,
	) {
		restart(isGrowing = true)
		pending = Damage(position, error.decoder())
	}

	fun sought() {
		pending = null
	}

	// A jump alone may be a seek. Only an explicit decode error followed by progress is a warning.
	fun damage(
		log: List<AppleLogEntry>,
		position: Double,
		audioOnly: Boolean,
	): Damage? {
		val fresh = log.drop(checked)
		checked = log.size
		val media = AVMediaTypeAudio.takeIf { audioOnly }
		val error = fresh.firstNotNullOfOrNull { it.decodeError(media) }
		if (pending == null && error != null) pending = Damage(position, error.decoder())
		val skipped = pending?.takeIf { position > it.atSeconds }
		if (skipped != null) pending = null
		return skipped
	}

	private fun AppleLogEntry.decodeError(media: String?): AppleError? {
		val error = AppleError(domain, code, text = comment, mediaType = media)
		val decode = domain == AVFoundationErrorDomain && code == AVErrorDecodeFailed
		return error.takeIf { decode || it.badVideoData() }
	}

	/** One look at a playing item: the pieces newly gone, and whether data still arrives. */
	fun lostSince(
		log: List<AppleLogEntry>,
		loadedEnd: Double,
	): Int {
		val lost: Int = lostPieces(log)
		if (loadedEnd > loadedUpTo) dataCameIn(log)
		loadedUpTo = loadedEnd
		return lost
	}

	/** How many pieces the log says are gone since the last look. */
	fun lostPieces(log: List<AppleLogEntry>): Int {
		val fresh: List<AppleLogEntry> = log.drop(heard)
		heard = log.size
		val lost = fresh.count { it.status() in GONE_STATUSES }
		if (lost > 0) refused = true
		return lost
	}

	/** Data arrived, so what failed before this is over. */
	fun dataCameIn(log: List<AppleLogEntry>) {
		answeredPast = log.size
	}

	/** True while a request failed to reach the server since data last arrived. */
	fun isLineAway(log: List<AppleLogEntry>): Boolean =
		log.drop(answeredPast).any { entry ->
			val unreachable = entry.domain == NSURLErrorDomain && entry.code in UNREACHED_CODES
			val status = HttpStatus.SERVICE_UNAVAILABLE
			val unavailable = entry.code == status.toLong() || "HTTP $status" in entry.comment.orEmpty()
			unreachable || unavailable
		}
}
