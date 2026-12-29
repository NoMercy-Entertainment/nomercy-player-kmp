// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.PreloadErrorPayload
import tv.nomercy.player.core.events.StreamError

private const val HIDDEN = "***"
private val ADDRESS = Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*://)([^\s/?#"']*@)?([^\s?#"']*)([?#][^\s"']*)?""")
private val BEARER = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]+""")
private val SECRET_PAIR =
	Regex("""(?i)\b(access_token|refresh_token|token|api_key|apikey|password|secret|signature|sig)=[^\s&"']+""")

/** [text] without anything that signs somebody in. The address itself stays, so that it can be found. */
internal fun redacted(text: String): String {
	val addresses: String =
		ADDRESS.replace(text) { found ->
			val (scheme, _, place) = found.destructured
			val query: String = found.groupValues.last()
			scheme + place + if (query.isEmpty()) "" else "${query.first()}$HIDDEN"
		}
	return SECRET_PAIR.replace(BEARER.replace(addresses, "$1 $HIDDEN"), "$1=$HIDDEN")
}

internal fun redacted(context: Map<String, Any?>): Map<String, Any?> = context.mapValues { redactedValue(it.value) }

/** Every event that carries the words of a failure. One built by hand passes no constructor that cleans it. */
internal fun cleanedEvent(data: Any?): Any? =
	when (data) {
		is PlayerErrorEvent -> data.redactedCopy()
		is PreloadErrorPayload -> data.copy(error = redactedValue(data.error))
		is StreamError -> data.redactedCopy()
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

private fun redactedValue(value: Any?): Any? =
	when (value) {
		is String -> redacted(value)
		is List<*> -> value.map(::redactedValue)
		is Map<*, *> -> value.mapValues { redactedValue(it.value) }
		else -> value
	}
