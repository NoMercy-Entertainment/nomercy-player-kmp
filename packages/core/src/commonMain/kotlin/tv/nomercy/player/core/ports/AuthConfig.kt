// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.jvm.JvmInline

/**
 * A header value that may have to be fetched rather than read.
 *
 * A token expires while a film plays, so a literal string is only correct for
 * the first request of a two-hour session. [Provided] is called per request,
 * which is what lets a host hand over a token it refreshed five minutes ago
 * without the player holding a stale one.
 */
public sealed interface AuthHeaderValue {
	@JvmInline
	public value class Literal(
		public val value: String,
	) : AuthHeaderValue

	/** Asked each time the header is needed. */
	public fun interface Provided : AuthHeaderValue {
		public suspend fun value(): String
	}
}

/** What a browser does with cookies on a cross-origin request. */
public enum class RequestCredentials(
	public val id: String,
) {
	OMIT("omit"),
	SAME_ORIGIN("same-origin"),
	INCLUDE("include"),
}

/**
 * How the player authenticates everything it fetches.
 *
 * [mediaAuthorization] is separate from [headers] and that separation is
 * load-bearing: a manifest and its segments go out through the engine rather
 * than through our fetch, and the only thing attached to them is one
 * `Authorization` value computed per URL.
 *
 * [refreshOnUnauthenticated] with [retryAfterRefresh] is the whole reason a
 * player survives a token expiring mid-film. Without them a 401 ends playback.
 */
public data class AuthConfig(
	/** `Authorization: Bearer` for [mediaOrigins]. Apple and desktop engines send it on to what a playlist names. */
	val bearerToken: AuthHeaderValue? = null,
	/** The `Authorization` of one media request, or null to send none. Replaces [mediaOrigins] for media. */
	val mediaAuthorization: ((url: String) -> String?)? = null,
	/** Extra headers on the requests the player itself makes. */
	val headers: Map<String, AuthHeaderValue> = emptyMap(),
	/** Not read by the native players: they keep no browser cookies. */
	val credentials: RequestCredentials? = null,
	/** Rewrites a URL before it is requested. While this is set a load is not pre-rolled. */
	val transformUrl: (suspend (url: String) -> String)? = null,
	/** Called on a 401, to refresh whatever expired. */
	val refreshOnUnauthenticated: (suspend () -> Unit)? = null,
	/** Retries after a refresh, 1 when not set. */
	val retryAfterRefresh: Int? = null,
	/** The origins that get [bearerToken], plus the base url's for the player's own requests. Unset: none. */
	val mediaOrigins: (() -> List<String>?)? = null,
	/** Receives the resolved URL and the request with its caller and authorization headers. */
	val signRequest: (suspend (url: String, request: FetchOptions) -> FetchOptions)? = null,
)
