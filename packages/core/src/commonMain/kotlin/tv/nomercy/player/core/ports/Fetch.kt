// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/**
 * The player's own HTTP requests.
 *
 * Suspending rather than callback-based, because every caller is already inside
 * a coroutine and a callback would make each one build its own bridge back —
 * several bridges, several ways of handling a cancellation.
 *
 * This is what the PLAYER fetches: manifests it parses itself, subtitles,
 * artwork, translations. Media segments never come through here on a native
 * engine — the engine downloads those itself, which is what AuthHeaderProvider
 * exists for.
 */
public fun interface Fetch {
	public suspend fun fetch(
		url: String,
		options: FetchOptions,
	): FetchResponse
}

// One HTTP request, as much of it as a plugin is allowed to decide. The token,
// the refresh-and-retry and the base URL are the host's business, which is why
// there is no auth header here for a plugin to get wrong.
public data class FetchOptions(
	val method: String = "GET",
	val headers: Map<String, String> = emptyMap(),
	val body: String? = null,
	// The request's binary half, which was missing while the RESPONSE has had
	// both since it was written. A DRM licence exchange POSTs a binary
	// challenge, so with a text-only body it could not be expressed at all —
	// and the plugin that needed it simply had no fetchLicense.
	//
	// Both, rather than one replacing the other: a plugin posting JSON wants
	// the string and one posting a challenge wants the bytes, and forcing
	// either through the other means an encoding step that corrupts the case
	// it was not written for.
	val bodyBytes: ByteArray? = null,
)

// A binary transport can hand over its array and defer UTF-8 decoding until
// a text consumer actually reads body. The text constructor also supports
// callers that supply a custom decoding or have only a String.
public class FetchResponse private constructor(
	public val status: Int,
	public val headers: Map<String, String>,
	private val text: Lazy<String>,
	public val bytes: ByteArray?,
) {
	public constructor(
		status: Int,
		headers: Map<String, String> = emptyMap(),
		body: String = "",
		bytes: ByteArray? = null,
	) : this(status, headers, lazyOf(body), bytes)

	public constructor(
		status: Int,
		headers: Map<String, String>,
		content: ByteArray,
	) : this(status, headers, lazy { content.decodeToString() }, content)

	public val body: String get() = text.value

	// Not a data class: the generated equals would compare bytes by identity,
	// so two identical responses would be unequal and any test asserting on one
	// would be asserting nothing.
	override fun equals(other: Any?): Boolean {
		if (this === other) return true
		if (other !is FetchResponse) return false
		return status == other.status &&
			headers == other.headers &&
			body == other.body &&
			bytesEqual(bytes, other.bytes)
	}

	override fun hashCode(): Int {
		var result: Int = status
		result = HASH_FACTOR * result + headers.hashCode()
		result = HASH_FACTOR * result + body.hashCode()
		result = HASH_FACTOR * result + (bytes?.contentHashCode() ?: 0)
		return result
	}

	override fun toString(): String =
		"FetchResponse(status=$status, headers=$headers, body=$text, bytes=${bytes?.size ?: 0} bytes)"

	private companion object {
		const val HASH_FACTOR = 31

		fun bytesEqual(
			left: ByteArray?,
			right: ByteArray?,
		): Boolean =
			when {
				left == null && right == null -> true
				left == null || right == null -> false
				else -> left.contentEquals(right)
			}
	}
}
