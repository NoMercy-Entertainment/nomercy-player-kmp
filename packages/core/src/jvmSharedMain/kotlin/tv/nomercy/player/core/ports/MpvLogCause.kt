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
import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.errors.PlatformAnswer
import tv.nomercy.player.core.errors.partOf
import tv.nomercy.player.core.errors.redacted
import tv.nomercy.player.core.net.HttpStatus
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URL
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException

private const val PROBE_TIMEOUT_MS = 3_000
private const val FIRST_FAILED_STATUS = 400

// Why mpv could not open a file. END_FILE says only "loading failed"; ffmpeg says the rest in the log.
internal data class MpvLogCause(
	val reason: ReasonCode,
	val httpStatus: Int?,
	// The line as mpv wrote it. It can name an address, so it is redacted before it leaves.
	val line: String,
	val refusedCertificate: Boolean = false,
)

// The cause mpv or the address named decides; without one, the error number does.
internal fun mpvFailure(
	message: String,
	error: Int,
	cause: MpvLogCause?,
): EngineFailure {
	val failure = EngineFailure(message, cause?.httpStatus ?: 0, cause?.reason ?: reasonOfMpvError(error))
	failure.part = cause?.let { partOf(it.reason) } ?: partOfMpvError(error)
	val refused = cause?.refusedCertificate == true
	if (refused) failure.mayResume = false
	failure.isFinal = refused || cause?.httpStatus == HttpStatus.FORBIDDEN
	val answer = PlatformAnswer("mpv $error", cause?.line?.let(::redacted), httpStatus = cause?.httpStatus)
	failure.facts = ErrorFacts(failure.part, answer)
	return failure
}

private val HTTP_STATUS = Regex("""^(?:http: )?HTTP error (\d{3})\b""")

private val UNREACHED: List<String> =
	listOf("tls:", "tcp: Failed to resolve hostname", "tcp: Connection to")

// Asks the address once after a failure that mpv wrote nothing about. Null: still not known.
internal fun probeMpvCause(
	url: String,
	headers: Map<String, String>,
): MpvLogCause? {
	if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
	var connection: HttpURLConnection? = null
	return try {
		connection = URL(url).openConnection() as HttpURLConnection
		connection.connectTimeout = PROBE_TIMEOUT_MS
		connection.readTimeout = PROBE_TIMEOUT_MS
		headers.forEach(connection::setRequestProperty)
		val status: Int = connection.responseCode
		if (status < FIRST_FAILED_STATUS) null else MpvLogCause(reasonOfStatus(status), status, "probe: HTTP $status")
	} catch (_: ProtocolException) {
		MpvLogCause(ReasonCode.SERVER_ERROR, null, "probe: redirected too many times")
	} catch (failure: IOException) {
		val kind: String = failure::class.java.simpleName
		val causes = generateSequence<Throwable>(failure) { it.cause }
		val refused = causes.any { it is CertificateException || it is SSLPeerUnverifiedException }
		MpvLogCause(ReasonCode.NETWORK_UNREACHABLE, null, "probe: $kind", refused)
	} finally {
		connection?.disconnect()
	}
}

// Null when the line names no cause. A 401 and a redirect loop write no line at all.
internal fun causeOfMpvLog(
	prefix: String,
	text: String,
): MpvLogCause? {
	if (prefix != "ffmpeg" && prefix != "curl") return null
	val line: String = text.trim()
	val status: Int? =
		HTTP_STATUS
			.find(line)
			?.groupValues
			?.get(1)
			?.toInt()
	return when {
		status != null -> MpvLogCause(reasonOfStatus(status), status, line)
		prefix == "curl" && line == "error: Could not resolve hostname" ->
			MpvLogCause(ReasonCode.NETWORK_UNREACHABLE, null, line)
		UNREACHED.any(line::startsWith) -> MpvLogCause(ReasonCode.NETWORK_UNREACHABLE, null, line, refusedCertificate(line))
		else -> null
	}
}

private const val UNTRUSTED_ROOT = "0x80090325"

private fun refusedCertificate(line: String): Boolean {
	if (!line.startsWith("tls:")) return false
	return line.contains(UNTRUSTED_ROOT, ignoreCase = true) || line.contains("certificate", ignoreCase = true)
}
