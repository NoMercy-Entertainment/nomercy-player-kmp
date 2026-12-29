// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

internal const val WHOLE_FILE = "whole-file"
internal const val TOO_LARGE = "too-large"

/** A downloaded file over the limit. It was told as [TOO_LARGE], so it is not reported again. */
internal class OverWholeFileLimit : IllegalStateException("subtitle file is over the whole-file limit")

/**
 * The files that are read whole because their windows failed, and only within
 * the size limit. A file read whole from the start never comes through here.
 */
internal class WholeFileFallback(
	private val limit: () -> Long,
	private val tell: (url: String, fallback: String, cause: Throwable) -> Unit,
) {
	private val taken = mutableSetOf<String>()

	// Taken without a header, so the size is only known when the file arrives.
	private val unsized = mutableSetOf<String>()

	fun has(url: String): Boolean = url in taken

	/** False when the file is over the limit and must not be asked for. */
	fun take(
		url: String,
		cause: Throwable,
		fileBytes: Long?,
	): Boolean {
		if (fileBytes != null && fileBytes > limit()) {
			tell(url, TOO_LARGE, cause)
			return false
		}
		taken += url
		if (fileBytes == null) unsized += url
		tell(url, WHOLE_FILE, cause)
		return true
	}

	/** Refuses a downloaded file before the engine gets it. */
	fun accept(
		url: String,
		bytes: Long,
	) {
		if (url !in unsized || bytes <= limit()) return
		val error = OverWholeFileLimit()
		tell(url, TOO_LARGE, error)
		throw error
	}

	fun clear() {
		taken.clear()
		unsized.clear()
	}
}
