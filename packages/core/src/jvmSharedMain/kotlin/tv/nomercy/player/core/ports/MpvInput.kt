// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.events.StreamFragmentLoadedPayload
import java.util.concurrent.ConcurrentLinkedQueue

internal expect fun prepareMpvInput(
	source: MpvAddress,
	options: LoadOptions,
): MpvInput

internal class MpvInput(
	val source: MpvAddress,
	val address: String = source.url,
	private val closeInput: () -> Unit = {},
) {
	val fragments = ConcurrentLinkedQueue<StreamFragmentLoadedPayload>()

	@Volatile var missingMap: MpvLogCause? = null

	fun close() = closeInput()

	// A zero seek reopens the first piece and cancels read-ahead on a paused stream.
	fun start(options: LoadOptions): String {
		val seconds =
			when {
				options.startPositionMs != 0L -> options.startPositionMs / MILLIS_PER_SECOND
				options.startAt != null -> options.startAt
				options.startFresh -> null
				else -> fragmentTime() ?: playlistTime()
			}
		return seconds?.takeIf { it.isFinite() && it > 0 }?.toString() ?: "none"
	}

	private fun fragmentTime(): Double? =
		source.url
			.substringAfter('#', "")
			.split('&')
			.firstOrNull { it.startsWith("t=") }
			?.removePrefix("t=")
			?.removePrefix("npt:")
			?.substringBefore(',')
			?.toDoubleOrNull()

	private fun playlistTime(): Double? {
		val lines = source.lines.orEmpty()
		if ("#EXT-X-ENDLIST" !in lines) return null
		val start = lines.firstOrNull { it.startsWith("#EXT-X-START:") } ?: return null
		val offset = start.substringAfter("TIME-OFFSET=", "").substringBefore(',').toDoubleOrNull()
		val duration =
			lines.filter { it.startsWith("#EXTINF:") }.sumOf {
				it.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
			}
		return offset?.let { if (it < 0) duration + it else it }?.coerceAtMost(duration)
	}

	private companion object {
		const val MILLIS_PER_SECOND = 1000.0
	}
}
