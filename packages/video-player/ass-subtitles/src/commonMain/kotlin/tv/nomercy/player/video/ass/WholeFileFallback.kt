// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse

internal const val WHOLE_FILE = "whole-file"
internal const val TOO_LARGE = "too-large"

private const val PARTIAL_CONTENT = 206

/** A file over the limit. */
private class OverWholeFileLimit : IllegalStateException("subtitle file is over the size limit")

/**
 * The size limit of a whole read. A read that replaces failed windows stays
 * inside [limit]; a track without windows may also use what [budget] allows.
 */
internal class WholeFileFallback(
	private val limit: () -> Long,
	private val budget: () -> Long,
	private val tooLarge: (url: String, bytes: Long?, limit: Long?, cause: Throwable) -> Unit,
	private val tell: (url: String, fallback: String, cause: Throwable) -> Unit,
) {
	private val taken = mutableSetOf<String>()

	// Taken without a header, so the size is only known when the file arrives.
	private val unsized = mutableSetOf<String>()

	private var refused: Throwable? = null

	/** Whether this failure was already told here, so it is not reported twice. */
	fun hasTold(cause: Throwable?): Boolean =
		generateSequence(cause) { it.cause }.any { it is OverWholeFileLimit || it === refused }

	/** The whole file, or a failure that was already told. */
	suspend fun read(
		url: String,
		fetch: suspend (FetchOptions) -> FetchResponse,
	): ByteArray =
		runCatching {
			val response = download(url, fetch)
			val bytes = response.bytes ?: response.body.encodeToByteArray()
			bytes.also { accept(url, it.size.toLong()) }
		}.getOrElse { error ->
			// Rethrown as it is, so the engine still knows the memory ran out.
			if (error.isFailedAllocation()) refuse(url, error)
			throw error
		}

	// One byte first: a server that honors ranges tells the size without sending the file.
	private suspend fun download(
		url: String,
		fetch: suspend (FetchOptions) -> FetchResponse,
	): FetchResponse {
		val first = fetch(FetchOptions(headers = mapOf("Range" to "bytes=0-0"))).requireOk()
		if (first.status != PARTIAL_CONTENT) return first
		val range = first.headers.entries.firstOrNull { it.key.equals("content-range", ignoreCase = true) }
		range
			?.value
			?.substringAfterLast('/')
			?.toLongOrNull()
			?.let { accept(url, it) }
		return fetch(FetchOptions()).requireOk()
	}

	fun has(url: String): Boolean = url in taken

	/** False when the file is over the limit and must not be asked for. */
	fun take(
		url: String,
		cause: Throwable,
		fileBytes: Long?,
	): Boolean {
		if (fileBytes != null && fileBytes > limit()) {
			tell(url, TOO_LARGE, cause)
			tooLarge(url, fileBytes, limit(), cause)
			return false
		}
		taken += url
		if (fileBytes == null) unsized += url
		tell(url, WHOLE_FILE, cause)
		return true
	}

	/** Refuses a file of this size before the engine gets it. */
	private fun accept(
		url: String,
		bytes: Long,
	) {
		// A fallback whose size was told was checked when it was taken.
		if (url in taken && url !in unsized) return
		val max = if (url in taken) limit() else maxOf(limit(), budget())
		if (bytes <= max) return
		val error = OverWholeFileLimit()
		if (url in taken) tell(url, TOO_LARGE, error)
		tooLarge(url, bytes, max, error)
		throw error
	}

	/** The heap could not hold the file, so its size and the limit are not known. */
	private fun refuse(
		url: String,
		cause: Throwable,
	) {
		refused = cause
		tooLarge(url, null, null, cause)
	}

	fun clear() {
		taken.clear()
		unsized.clear()
	}
}
