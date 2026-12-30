// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import tv.nomercy.player.core.events.AuthFailedPayload
import tv.nomercy.player.core.events.BackendErrorPayload
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.PlaylistErrorPayload
import tv.nomercy.player.core.events.PluginFailedPayload
import tv.nomercy.player.core.events.PreloadErrorPayload
import tv.nomercy.player.core.events.StreamError

private const val HIDDEN = "***"
private val ADDRESS = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*://)([^\s/?#"']*@)?([^\s?#"']*)([?#][^\s"']*)?""")
private val BEARER = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]+""")

// Everything after the name to the end of the line; a quoted value ends at its quote.
private val SECRET_HEADER =
	Regex(
		"""(?i)\b(set-cookie|cookie|proxy-authorization|authorization|x-api-key|x-auth-token)""" +
			"""((?:\\*["'])?\s*[:=]\s*)""" +
			"""(?:(\\+["'])(?:(?!\3)[^\r\n])*|(["'])(?:\\.|(?!\4)[^\\\r\n])*|[^\r\n]+)""",
	)
private val SECRET_PAIR =
	Regex("""(?i)\b(access_token|refresh_token|token|api_key|apikey|password|secret|signature|sig)=[^\s&"']+""")
private val SECRET_NAME =
	Regex("""(?i)(authorization|proxy-authorization|(set-)?cookie|x-api-key|api[-_]?key|password|[\w-]*(token|secret))""")

/** [text] without anything that signs somebody in. The address itself stays, so that it can be found. */
internal fun redacted(text: String): String {
	val addresses: String =
		ADDRESS.replace(text) { found ->
			val (scheme, _, place) = found.destructured
			val query: String = found.groupValues.last()
			scheme + place + if (query.isEmpty()) "" else "${query.first()}$HIDDEN"
		}
	val headers: String =
		SECRET_HEADER.replace(addresses) { found -> found.groupValues.drop(1).joinToString("") + HIDDEN }
	return SECRET_PAIR.replace(BEARER.replace(headers, "$1 $HIDDEN"), "$1=$HIDDEN")
}

internal fun redacted(context: Map<String, Any?>): Map<String, Any?> =
	context.mapValues { redactedEntry(it.key, it.value) }

/** Every event that carries the words of a failure. One built by hand passes no constructor that cleans it. */
internal fun cleanedEvent(data: Any?): Any? =
	when (data) {
		is PlayerErrorEvent -> data.redactedCopy()
		is PlaylistErrorPayload -> data.copy(url = redacted(data.url), error = redactedValue(data.error))
		is PluginFailedPayload -> data.copy(error = redactedValue(data.error))
		is PreloadErrorPayload -> data.copy(error = redactedValue(data.error))
		is StreamError -> data.redactedCopy()
		is BackendErrorPayload -> data.copy(error = redactedValue(data.error))
		is AuthFailedPayload -> data.copy(error = redactedValue(data.error))
		is Throwable -> safeCause(data)
		else -> data
	}

private fun StreamError.redactedCopy(): StreamError {
	val clean: StreamError = copy(details = redacted(details))
	clean.reason = reason
	clean.context = redacted(context)
	return clean
}

internal fun PlayerErrorEvent.redactedCopy(): PlayerErrorEvent {
	val clean: PlayerErrorEvent =
		copy(message = redacted(message), suggestion = suggestion?.let(::redacted), context = redacted(context))
	clean.where = where?.let { place -> place.copy(id = place.id?.let(::redacted)) }
	clean.count = count
	clean.traceId = traceId
	return clean
}

// A header map tells what a value is by its name alone.
private fun redactedEntry(
	name: Any?,
	value: Any?,
): Any? = if (value != null && isSecretName(name)) HIDDEN else redactedValue(value)

private fun isSecretName(name: Any?): Boolean = name is String && SECRET_NAME.matches(name)

private fun redactedValue(value: Any?): Any? =
	when (value) {
		is String -> redacted(value)
		is List<*> -> value.map(::redactedValue)
		is Map<*, *> -> value.mapValues { redactedEntry(it.key, it.value) }
		is Throwable -> safeCause(value)
		else -> value
	}
