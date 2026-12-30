// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.net.originOf
import tv.nomercy.player.core.ports.AuthConfig
import tv.nomercy.player.core.ports.AuthHeaderValue
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.HeaderGate
import tv.nomercy.player.core.ports.Logger
import kotlin.concurrent.Volatile

private const val AUTHORIZATION = "Authorization"

/** The controller a player builds from `auth` in its config. */
internal class ConfigAuthController(
	private val config: AuthConfig,
	private val baseUrl: () -> String?,
	private val logger: Logger,
) : AuthController() {
	// The media engine asks for its headers on its own threads and cannot wait for a fetched token.
	@Volatile
	private var lastToken: String? = (config.bearerToken as? AuthHeaderValue.Literal)?.value
	private var warned = false

	/** A url that is rewritten by waiting for something is not known to a pre-roll. */
	val rewritesUrls: Boolean get() = config.transformUrl != null

	override suspend fun resolveUrl(url: String): String = config.transformUrl?.invoke(url) ?: url

	override suspend fun signRequest(
		url: String,
		request: FetchOptions,
	): FetchOptions {
		val headers: MutableMap<String, String> = mutableMapOf()
		val token: AuthHeaderValue? = config.bearerToken
		if (token != null && mayCarryToken(url)) {
			valueOf(token).takeIf { it.isNotEmpty() }?.let { headers[AUTHORIZATION] = "Bearer $it" }
		}
		for ((name, value) in config.headers) {
			valueOf(value).takeIf { it.isNotEmpty() }?.let { headers[name] = it }
		}

		val prepared = request.copy(headers = headers + request.headers)
		return config.signRequest?.invoke(url, prepared) ?: prepared
	}

	override suspend fun mediaHeaders(url: String): Map<String, String> {
		val token: AuthHeaderValue? = config.bearerToken.takeIf { config.mediaAuthorization == null }
		if (token != null && hasList()) lastToken = valueOf(token)

		return requestHeaders(url)
	}

	override fun requestHeaders(url: String): Map<String, String> {
		val own: ((String) -> String?)? = config.mediaAuthorization
		val value: String? =
			when {
				own != null -> own(url)
				config.bearerToken != null && mayCarryToken(url) ->
					lastToken?.takeIf { it.isNotEmpty() }?.let { "Bearer $it" }
				else -> null
			}

		return value?.let { mapOf(AUTHORIZATION to it) }.orEmpty()
	}

	/** What an engine sends with one of its own requests. Null: what the load carried goes everywhere. */
	fun headerGate(): HeaderGate? =
		when {
			config.mediaAuthorization != null ->
				HeaderGate { url, carried -> carried - AUTHORIZATION + requestHeaders(url) }
			config.mediaOrigins != null ->
				HeaderGate { url, carried -> if (isListed(url)) carried + requestHeaders(url) else emptyMap() }
			else -> null
		}

	/** Null: no list is set, so the older artwork hook sends where it always did. */
	fun artworkFilter(): ((String) -> Boolean)? = config.mediaOrigins?.let { { url: String -> isListed(url) } }

	override suspend fun refresh(): Boolean {
		config.refreshOnUnauthenticated?.invoke()
		return true
	}

	override fun retryAfterRefresh(): Int =
		if (config.refreshOnUnauthenticated == null) 0 else config.retryAfterRefresh ?: 1

	private fun hasList(): Boolean {
		if (config.mediaOrigins != null) return true
		if (!warned) {
			warned = true
			logger.warn("auth.bearerToken is sent nowhere until auth.mediaOrigins names the origins that get it")
		}
		return false
	}

	private fun mayCarryToken(url: String): Boolean = hasList() && isListed(url)

	// The origin of the player's base url counts as listed.
	private fun isListed(url: String): Boolean {
		val base: String? = baseUrl()
		val target: String = originOf(url, base) ?: return false
		val listed: List<String> = config.mediaOrigins?.invoke().orEmpty()

		return listed.any { originOf(it) == target } || (base != null && originOf(base) == target)
	}

	private suspend fun valueOf(value: AuthHeaderValue): String =
		when (value) {
			is AuthHeaderValue.Literal -> value.value
			is AuthHeaderValue.Provided -> value.value()
		}
}
