// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The address a car is handed for a cover.
//
// A car opens the address from its own process, so every assertion here is
// about what that process can and cannot learn from it.
class ArtworkLinksTest {

    private val links = ArtworkLinks()

    @Test
    fun aCoverOnTheServerBecomesALinkAnotherProcessCanOpen() {
        val link: String? = links.linkFor("https://media.example.test/images/cover.jpg", AUTHORITY)

        assertTrue(link!!.startsWith(PREFIX), "the car was handed an address it cannot open: $link")
        assertTrue(ArtworkLinks.isKey(link.removePrefix(PREFIX)), "the key is not the shape the provider accepts")
    }

    @Test
    fun theLinkLeadsBackToTheCoverItWasMadeFor() {
        val link: String = links.linkFor("https://media.example.test/images/cover.jpg", AUTHORITY)!!

        assertEquals("https://media.example.test/images/cover.jpg", links.urlFor(link.removePrefix(PREFIX)))
    }

    @Test
    fun theLinkDoesNotCarryTheAddressOfTheServer() {
        val link: String = links.linkFor("https://media.example.test:7626/cover.jpg?token=placeholder", AUTHORITY)!!

        assertFalse("media.example.test" in link, "the link gives away where the server is")
        assertFalse("placeholder" in link, "the link gives away a part of the address")
    }

    @Test
    fun theSameCoverGetsTheSameLinkSoACarFetchesItOnce() {
        val first: String? = links.linkFor("https://media.example.test/a.jpg", AUTHORITY)

        assertEquals(first, links.linkFor("https://media.example.test/a.jpg", AUTHORITY))
        assertNotEquals(first, links.linkFor("https://media.example.test/b.jpg", AUTHORITY))
    }

    @Test
    fun aTrackWithoutACoverGetsNoLink() {
        assertNull(links.linkFor(null, AUTHORITY))
        assertNull(links.linkFor("   ", AUTHORITY))
    }

    @Test
    fun anAddressTheSystemAlreadyOpensIsLeftAlone() {
        assertEquals("content://media/external/1", links.linkFor("content://media/external/1", AUTHORITY))
        assertEquals("/images/cover.jpg", links.linkFor("/images/cover.jpg", AUTHORITY))
    }

    @Test
    fun withNoProviderToAnswerTheAddressGoesOutAsItCameIn() {
        assertEquals(
            "https://media.example.test/a.jpg",
            links.linkFor("https://media.example.test/a.jpg", authority = null),
        )
    }

    @Test
    fun aKeyNobodyWasHandedLeadsNowhere() {
        assertNull(links.urlFor("0123456789abcdef0123456789abcdef"))
    }

    @Test
    fun onlyTheExactShapeOfAKeyIsOne() {
        assertTrue(ArtworkLinks.isKey("0123456789abcdef0123456789abcdef"))
        assertFalse(ArtworkLinks.isKey("../../databases/app.db"), "a path was accepted as a key")
        assertFalse(ArtworkLinks.isKey("0123456789abcdef"), "a short key was accepted")
        assertFalse(ArtworkLinks.isKey("0123456789ABCDEF0123456789ABCDEF"), "upper case was accepted")
    }

    @Test
    fun theOldestLinkIsForgottenOnceThereAreTooMany() {
        val small = ArtworkLinks(capacity = 2)
        val first: String = small.linkFor("https://media.example.test/1.jpg", AUTHORITY)!!.removePrefix(PREFIX)
        small.linkFor("https://media.example.test/2.jpg", AUTHORITY)
        small.linkFor("https://media.example.test/3.jpg", AUTHORITY)

        assertNull(small.urlFor(first), "more links are remembered than the limit allows")
    }

    private companion object {
        const val AUTHORITY = "tv.example.app.nomercy-artwork"
        const val PREFIX = "content://tv.example.app.nomercy-artwork/"
    }
}
