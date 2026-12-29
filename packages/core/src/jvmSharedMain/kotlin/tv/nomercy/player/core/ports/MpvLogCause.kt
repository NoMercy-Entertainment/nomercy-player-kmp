// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.reasonOfStatus

// Why mpv could not open a file. END_FILE says only "loading failed"; ffmpeg says the rest in the log.
internal data class MpvLogCause(
	val reason: ReasonCode,
	val httpStatus: Int?,
	// The line as mpv wrote it. It can name an address, so it is redacted before it leaves.
	val line: String,
)

private val HTTP_STATUS = Regex("""^http: HTTP error (\d{3})""")

private val UNREACHED: List<String> =
	listOf("tls:", "tcp: Failed to resolve hostname", "tcp: Connection to")

// Null when the line names no cause. A 401 and a redirect loop write no line at all.
internal fun causeOfMpvLog(
	prefix: String,
	text: String,
): MpvLogCause? {
	if (prefix != "ffmpeg") return null
	val line: String = text.trim()
	val status: Int? = HTTP_STATUS.find(line)?.groupValues?.get(1)?.toInt()
	return when {
		status != null -> MpvLogCause(reasonOfStatus(status), status, line)
		UNREACHED.any(line::startsWith) -> MpvLogCause(ReasonCode.NETWORK_UNREACHABLE, null, line)
		else -> null
	}
}
