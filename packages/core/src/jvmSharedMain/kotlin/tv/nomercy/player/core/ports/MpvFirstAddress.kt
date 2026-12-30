// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

private const val HOP_TIMEOUT_MILLIS = 5_000
private const val MAX_HOPS = 5
private val REDIRECTS: Set<Int> = setOf(301, 302, 303, 307, 308)
private val WEB_ADDRESS = Regex("^https?://.*", RegexOption.IGNORE_CASE)

internal class MpvAddress(
	val url: String,
	val lines: List<String>? = null,
)

/**
 * The address the engine opens for a load.
 *
 * libmpv keeps one header list for every request and takes it along on a redirect,
 * so the redirects of a load with a token are followed here, one check per hop.
 */
internal class MpvFirstAddress {
	@Volatile private var turn: Int = 0

	@Volatile private var active: MpvAddress? = null

	fun current(source: MpvAddress): Boolean = active === source

	@Synchronized
	fun drop(): Int {
		turn += 1
		active = null
		return turn
	}

	/** Null: another load or a stop came in while the address was asked. */
	suspend fun of(
		url: String,
		opts: LoadOptions,
	): MpvAddress? {
		val mine: Int = drop()
		val guarded = opts.headerGate != null && carriesToken(opts.headersAt(url))
		val address =
			if (guarded || isMpvPlaylist(url)) {
				withContext(Dispatchers.IO) { followed(url, opts) }
			} else {
				MpvAddress(url)
			}
		return synchronized(this) { address.takeIf { mine == turn }?.also { active = it } }
	}

	private fun carriesToken(headers: Map<String, String>): Boolean =
		headers.keys.any { it.equals("Authorization", ignoreCase = true) }

	private fun followed(
		url: String,
		options: LoadOptions,
	): MpvAddress {
		var address = MpvAddress(url)
		var hops = 0
		while (hops < MAX_HOPS && address.lines == null) {
			address = nextOf(address.url, options.headersAt(address.url)) ?: break
			hops += 1
		}

		return address
	}

	// Null: this address answers itself, or cannot be asked; the engine then reports why.
	private fun nextOf(
		address: String,
		headers: Map<String, String>,
	): MpvAddress? {
		if (!WEB_ADDRESS.matches(address)) return null
		var connection: HttpURLConnection? = null
		return try {
			connection = URI(address).toURL().openConnection() as HttpURLConnection
			connection.instanceFollowRedirects = false
			connection.connectTimeout = HOP_TIMEOUT_MILLIS
			connection.readTimeout = HOP_TIMEOUT_MILLIS
			headers.forEach(connection::setRequestProperty)
			val isMoved: Boolean = connection.responseCode in REDIRECTS
			val target: String? = if (isMoved) connection.getHeaderField("Location") else null
			when {
				target != null -> redirect(address, target)
				isMpvPlaylist(address) && connection.responseCode == HttpURLConnection.HTTP_OK ->
					MpvAddress(address, connection.playlistLines())
				else -> null
			}
		} catch (_: IOException) {
			null
		} catch (_: IllegalArgumentException) {
			null
		} finally {
			connection?.disconnect()
		}
	}

	private fun redirect(
		address: String,
		target: String,
	): MpvAddress? {
		val destination = URI(address).resolve(target)
		return MpvAddress(destination.toString()).takeIf { WEB_ADDRESS.matches(it.url) }
	}
}
