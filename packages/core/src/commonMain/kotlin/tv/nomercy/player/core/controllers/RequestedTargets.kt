// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceRequest
import tv.nomercy.player.core.device.SourceRequester

/** A server that has not answered by then is not going to start a source in time for a viewer. */
private const val REQUEST_TIMEOUT_MS = 30_000L

/** The next source or item does not wait longer than this for the server to let go of the last one. */
private const val RELEASE_TIMEOUT_MS = 5_000L

/** What the server made for one item, from the request until it may stop. */
internal class RequestedTargets(
	private val requester: SourceRequester?,
	private val onReleaseFailed: (Throwable) -> Unit,
) {
	private var asking: Job? = null

	/** The target that plays, and the one that plays on while its successor starts. */
	private var current: SourceAnswer.Ready? = null
	private var leaving: SourceAnswer.Ready? = null

	/** Without a requester nobody can make a target. */
	val canAsk: Boolean get() = requester != null

	/** The server keeps something alive for this item. */
	val isHeld: Boolean get() = current != null || leaving != null

	/** Null when another item was wanted meanwhile. */
	suspend fun ask(request: SourceRequest): SourceAnswer? {
		var reply: SourceAnswer? = null
		var isTooLate = false
		coroutineScope {
			val job: Job =
				launch {
					withTimeoutOrNull(REQUEST_TIMEOUT_MS) { reply = requester?.request(request) }
					isTooLate = reply == null
				}
			asking = job
			job.join()
			asking = null
		}
		(reply as? SourceAnswer.Ready)?.let { ready -> current = ready }
		return reply ?: SourceAnswer.Refused(ReasonCode.SYSTEM_NO_ANSWER, offer = null).takeIf { isTooLate }
	}

	/** Another item is wanted: nobody waits for the open request. */
	fun stopAsking() {
		asking?.cancel()
	}

	/** While a request is open only the target that plays on hears it. */
	suspend fun seek(seconds: Double) {
		val playing: SourceAnswer.Ready? = leaving ?: current
		playing?.seek?.invoke(seconds)
	}

	/** The next source is on its way, and this one plays until it is there. */
	fun leave() {
		leaving = current
		current = null
	}

	/** There is no next source, so this one stays. */
	fun stay() {
		current = leaving
		leaving = null
	}

	/** The engine holds the next source. */
	suspend fun left() {
		val old: SourceAnswer.Ready? = leaving
		leaving = null
		old?.let { ready -> letGo(ready) }
	}

	/** The server may stop everything it made for this item. */
	suspend fun release() {
		left()
		val old: SourceAnswer.Ready? = current
		current = null
		old?.let { ready -> letGo(ready) }
	}

	// The app's own code: its failure is told and never stops the next source or item.
	private suspend fun letGo(ready: SourceAnswer.Ready) {
		try {
			withTimeoutOrNull(RELEASE_TIMEOUT_MS) { ready.release() }
		} catch (cause: CancellationException) {
			throw cause
		} catch (
			@Suppress("TooGenericExceptionCaught") cause: Throwable,
		) {
			onReleaseFailed(cause)
		}
	}
}
