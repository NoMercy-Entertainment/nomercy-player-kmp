// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import tv.nomercy.player.core.ports.PlayerJson

/** The library's web receiver, the web library's `DEFAULT_CAST_RECEIVER_APP_ID`. */
public const val DEFAULT_CAST_RECEIVER_APP_ID: String = "67363BCF"

/** How long a start or a load may take before it ends with an error. */
public const val CAST_ANSWER_MS: Long = 30_000

/**
 * The sign-in data an app hands to its own receiver. The library carries it and
 * never reads, logs or stores it; [toString] does not print it.
 */
public data class CastCredentials(
	val credentials: String,
	val credentialsType: String? = null,
) {
	override fun toString(): String = "CastCredentials(type=$credentialsType, credentials=***)"
}

/** One Google Cast load, the same fields on the sending and the receiving side. */
public data class GoogleCastLoad(
	val contentId: String,
	val contentType: String = "",
	val streamType: CastStreamType = CastStreamType.BUFFERED,
	val positionSeconds: Double = 0.0,
	val autoplay: Boolean = true,
	val title: String? = null,
	val subtitle: String? = null,
	val images: List<String> = emptyList(),
	/** The `customData` object of the load, as JSON text. */
	val customData: String? = null,
	val credentials: CastCredentials? = null,
	/** An episode's series, season and number, the web receiver's metadata fields. */
	val seriesTitle: String? = null,
	val season: Int? = null,
	val episode: Int? = null,
	/** The media's text tracks, Google's `media.tracks`. */
	val tracks: List<CastTrack> = emptyList(),
	/** The tracks that play from the start. */
	val activeTrackIds: List<Long> = emptyList(),
	/** The media of each item of Google's `queueData.items`; empty for a load of one item. */
	val queue: List<GoogleCastLoad> = emptyList(),
	/** Google's `queueData.startIndex`, the item of [queue] that plays. */
	val queueIndex: Int = 0,
)

// Both the message type and the field that carries the data.
private const val CREDENTIALS: String = "credentials"

/** Sender to receiver: new sign-in data while a session runs. */
public fun castCredentialsMessage(credentials: CastCredentials): String =
	buildJsonObject {
		put("type", CREDENTIALS)
		put(CREDENTIALS, credentials.credentials)
		credentials.credentialsType?.let { put("credentialsType", it) }
	}.toString()

/** Receiver to sender: the sign-in data ran out, send new data. */
public fun castCredentialsRequest(): String = buildJsonObject { put("type", CREDENTIALS) }.toString()

/** Receiver to sender: loading or playing failed. */
public fun castErrorMessage(
	reason: String,
	code: Int? = null,
): String =
	buildJsonObject {
		put("type", "error")
		put("reason", reason)
		code?.let { put("code", it) }
	}.toString()

/** The sign-in data of a `credentials` message, or null when [raw] is anything else. */
public fun parseCastCredentials(raw: String): CastCredentials? {
	val message: JsonObject = credentialsObject(raw) ?: return null
	val credentials: String = message.text(CREDENTIALS) ?: return null
	return CastCredentials(credentials, message.text("credentialsType"))
}

/** True when the receiver asks for new sign-in data. */
public fun isCastCredentialsRequest(raw: String): Boolean {
	val message: JsonObject = credentialsObject(raw) ?: return false
	return message.text(CREDENTIALS) == null
}

private fun credentialsObject(raw: String): JsonObject? {
	val parsed = runCatching { PlayerJson.instance.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
	return parsed.takeIf { it.text("type") == CREDENTIALS }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
