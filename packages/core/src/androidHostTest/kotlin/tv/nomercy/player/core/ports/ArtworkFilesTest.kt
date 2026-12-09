// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The cover files a car reads.
//
// The fetch and the image decoder are stand-ins: what is pinned here is when
// the server is asked, and that a car is never handed a broken file.
class ArtworkFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val fetched = mutableListOf<String>()
    private var now = 1_000_000L

    private fun files(
        fetch: (String) -> ByteArray? = { url -> url.toByteArray() },
        toJpeg: (ByteArray) -> ByteArray? = { it },
        maxFiles: Int = 64,
    ) = ArtworkFiles(
        directory = File(folder.root, "covers"),
        fetch = { url ->
            fetched += url
            fetch(url)
        },
        toJpeg = toJpeg,
        maxFiles = maxFiles,
        clock = { now.also { now += 1_000L } },
    )

    @Test
    fun theFirstRequestFetchesTheCoverAndHandsBackTheFile() {
        val file: File? = files().fileFor(KEY_A) { "https://media.example.test/a.jpg" }

        assertContentEquals("https://media.example.test/a.jpg".toByteArray(), file!!.readBytes())
    }

    @Test
    fun aCoverAlreadyOnDiskIsNotFetchedAgain() {
        val files = files()
        files.fileFor(KEY_A) { "https://media.example.test/a.jpg" }
        files.fileFor(KEY_A) { "https://media.example.test/a.jpg" }

        assertEquals(1, fetched.size, "the server was asked twice for one cover")
    }

    @Test
    fun aCoverOnDiskIsServedEvenWhenItsLinkIsForgotten() {
        files().fileFor(KEY_A) { "https://media.example.test/a.jpg" }

        val afterRestart: File? = files().fileFor(KEY_A) { null }

        assertTrue(afterRestart!!.isFile, "a cover the phone already has was refused")
    }

    @Test
    fun aKeyNobodyWasHandedGetsNothingAndAsksNobody() {
        assertNull(files().fileFor(KEY_A) { null })
        assertTrue(fetched.isEmpty(), "the server was asked for a cover nobody published")
    }

    @Test
    fun somethingThatIsNotAKeyNeverBecomesAFileName() {
        assertNull(files().fileFor("../../shared_prefs/auth") { "https://media.example.test/a.jpg" })
        assertTrue(fetched.isEmpty(), "a path was fetched as if it were a cover")
    }

    @Test
    fun aServerThatDoesNotAnswerLeavesNoFileBehind() {
        val files = files(fetch = { null })

        assertNull(files.fileFor(KEY_A) { "https://media.example.test/a.jpg" })
        assertFalse(File(folder.root, "covers/$KEY_A.jpg").exists(), "a failed fetch left a file a car would read")
    }

    @Test
    fun anAnswerThatIsNotAnImageIsNotHandedToTheCar() {
        val files = files(toJpeg = { null })

        assertNull(files.fileFor(KEY_A) { "https://media.example.test/login.html" })
    }

    @Test
    fun aFailedCoverIsTriedAgainTheNextTimeItIsAskedFor() {
        var answers = false
        val files = files(fetch = { url -> if (answers) url.toByteArray() else null })
        files.fileFor(KEY_A) { "https://media.example.test/a.jpg" }
        answers = true

        assertTrue(files.fileFor(KEY_A) { "https://media.example.test/a.jpg" }!!.isFile)
    }

    @Test
    fun theOldestCoversAreRemovedOnceThereAreTooMany() {
        val files = files(maxFiles = 2)
        val first: File = files.fileFor(KEY_A) { "https://media.example.test/a.jpg" }!!
        files.fileFor(KEY_B) { "https://media.example.test/b.jpg" }
        val newest: File = files.fileFor(KEY_C) { "https://media.example.test/c.jpg" }!!

        assertFalse(first.exists(), "the oldest cover was kept past the limit")
        assertTrue(newest.isFile, "the cover just fetched was removed")
        assertEquals(2, File(folder.root, "covers").listFiles()!!.size)
    }

    private companion object {
        const val KEY_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val KEY_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val KEY_C = "cccccccccccccccccccccccccccccccc"
    }
}
