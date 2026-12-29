// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorTimedOut
import tv.nomercy.player.core.net.HttpStatus

/** One line of an item's error log. */
internal data class AppleLogEntry(
	val domain: String?,
	val code: Long,
	val comment: String?,
)

/** AVPlayer skips a piece with one of these answers and only says so in the log. */
private val GONE_ANSWERS: List<String> = listOf("HTTP 404", "HTTP 410")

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

	fun restart() {
		heard = 0
		answeredPast = 0
		loadedUpTo = 0.0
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
		return fresh.count { entry -> GONE_ANSWERS.any { it in entry.comment.orEmpty() } }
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
