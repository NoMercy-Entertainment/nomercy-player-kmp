// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.net

private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*):")

// A backslash ends the authority as a slash does: the engines read it so, and a stranger must not hide behind it.
private val AUTHORITY = Regex("^[/\\\\]{2}([^/\\\\?#]*)")
private val DEFAULT_PORTS: Map<String, String> = mapOf("http" to "80", "https" to "443")

/**
 * Scheme, host and port of a web address, the way two addresses are compared.
 * A relative [url] takes the origin of [base]. Null: there is no origin to trust.
 */
internal fun originOf(
	url: String,
	base: String? = null,
): String? {
	val address: String = url.trim()
	val scheme: MatchResult? = SCHEME.find(address)
	if (scheme != null) {
		return originAfter(scheme.groupValues[1].lowercase(), address.substring(scheme.value.length))
	}

	val own: String = base?.let { originOf(it) } ?: return null
	return if (AUTHORITY.containsMatchIn(address)) originAfter(own.substringBefore(':'), address) else own
}

private fun originAfter(
	scheme: String,
	rest: String,
): String? {
	val standard: String = DEFAULT_PORTS[scheme] ?: return null
	val authority: String = AUTHORITY.find(rest)?.groupValues?.get(1) ?: return null

	return serverOf(authority.substringAfterLast('@').lowercase(), standard)?.let { "$scheme://$it" }
}

/** `host:port`, or null when the text names no readable host and port. */
private fun serverOf(
	server: String,
	standard: String,
): String? {
	val host: String = hostOf(server)
	val port: String = server.substring(host.length).removePrefix(":").ifEmpty { standard }
	val readable: Boolean = host.isNotEmpty() && ' ' !in host && port.all(Char::isDigit)

	return if (readable) "$host:$port" else null
}

// Empty for a bracket that is never closed.
private fun hostOf(server: String): String =
	if (server.startsWith('[')) server.substring(0, server.indexOf(']') + 1) else server.substringBefore(':')
