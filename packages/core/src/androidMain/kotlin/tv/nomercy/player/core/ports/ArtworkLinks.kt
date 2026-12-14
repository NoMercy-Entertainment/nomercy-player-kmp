// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.security.MessageDigest

// Turns the address of a cover into one another process can open.
//
// A cover sits on the viewer's own server, behind the login, and the session
// used to publish that address as it was. The notification is drawn from a
// bitmap this process loads, so it had the cover. Android's Bluetooth stack
// and Android Auto do not use that bitmap: each opens the address from its own
// process, where the server is out of reach and there is no token. The car
// drew its placeholder.
//
// The link carries a key and never the address. A link that carried the
// address would let any app on the phone fetch any URL with the viewer's
// token; a key opens only a cover this process itself published.
internal class ArtworkLinks(
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private val urls =
        object : LinkedHashMap<String, String>(INITIAL_SIZE, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean = size > capacity
        }

    // Null authority means no provider to answer the link (a host test, or a
    // process whose startup never ran), so the address goes out as it came in.
    // Only a web address is swapped: anything else is either already openable
    // by the system (content, android.resource) or not an address at all.
    fun linkFor(
        url: String?,
        authority: String?,
    ): String? {
        val address: String = url?.trim().orEmpty()
        val isWebAddress: Boolean = address.startsWith("http://") || address.startsWith("https://")
        return when {
            address.isEmpty() -> null
            authority == null || !isWebAddress -> address
            else -> {
                val key: String = keyOf(address)
                synchronized(urls) { urls[key] = address }
                "content://$authority/$key"
            }
        }
    }

    fun urlFor(key: String): String? = synchronized(urls) { urls[key] }

    internal companion object {
        // A browse list can hold hundreds of rows, and a car asks for a row's
        // cover long after it was listed.
        const val DEFAULT_CAPACITY = 2_048
        private const val INITIAL_SIZE = 64
        private const val LOAD_FACTOR = 0.75f
        private const val KEY_BYTES = 16

        private val KEY = Regex("^[0-9a-f]{32}$")

        // The exact shape and nothing else, so no other text is ever used as a file name.
        fun isKey(text: String): Boolean = KEY.matches(text)

        fun keyOf(url: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(url.toByteArray(Charsets.UTF_8))
                .take(KEY_BYTES)
                .joinToString("") { byte -> "%02x".format(byte) }
    }
}
