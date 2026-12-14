// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The cover a car reads, on a device.
//
// The Bluetooth stack opens the address the platform session publishes, so the
// session is read through the platform MediaController and the provider is
// opened through the ContentResolver, the way that stack does both.
@UnstableApi
class NoMercyArtworkProviderTest {
    private fun context(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun authority(): String = context().packageName + ".nomercy-artwork"

    @Test
    fun theCoverAddressTheSessionPublishesIsOneAnotherProcessCanOpen() {
        var session: androidx.media3.session.MediaSession? = null
        var controller: android.media.session.MediaController? = null

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val bridge = TransportSimpleBasePlayer(updateWindowMs = 0)
            val built =
                androidx.media3.session.MediaSession
                    .Builder(context(), bridge)
                    .setId("cover-address-a-car-can-open")
                    .build()
            session = built
            controller = android.media.session.MediaController(context(), built.platformToken)
            bridge.setNowPlaying(
                NowPlaying(title = "First Light", artworkUrl = "https://media.example.test/images/cover.jpg"),
            )
        }

        var published: String? = null
        val deadline: Long = android.os.SystemClock.elapsedRealtime() + AWAIT_MS
        while (published == null && android.os.SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_MS)
            published = controller?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { session?.release() }

        assertTrue(
            published.orEmpty().startsWith("content://${authority()}/"),
            "the session published a cover address only this app can open: $published",
        )
    }

    @Test
    fun aLinkNobodyPublishedOpensNothing() {
        val unknown: Uri = Uri.parse("content://${authority()}/0123456789abcdef0123456789abcdef")

        assertFailsWith<FileNotFoundException> { context().contentResolver.openFileDescriptor(unknown, "r") }
    }

    @Test
    fun aLinkWithAPathInsteadOfAKeyOpensNothing() {
        val path: Uri = Uri.parse("content://${authority()}/..%2F..%2Fshared_prefs%2Fauth.xml")

        assertFailsWith<FileNotFoundException> { context().contentResolver.openFileDescriptor(path, "r") }
    }

    @Test
    fun aCoverCannotBeWrittenThroughTheLink() {
        val link: Uri = Uri.parse(SystemArtwork.linkFor("https://media.example.test/images/cover.jpg"))

        assertFailsWith<FileNotFoundException> { context().contentResolver.openFileDescriptor(link, "w") }
    }

    @Test
    fun aLargeCoverIsShrunkToWhatACarScreenShows() {
        val jpeg: ByteArray = boundedJpeg(image(width = 3_000, height = 1_500), maxEdge = 720)!!

        val shrunk: Bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(720, shrunk.width)
        assertEquals(360, shrunk.height)
    }

    @Test
    fun aSmallCoverKeepsItsSize() {
        val jpeg: ByteArray = boundedJpeg(image(width = 300, height = 300), maxEdge = 720)!!

        val kept: Bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(300, kept.width)
        assertEquals(300, kept.height)
    }

    @Test
    fun anythingButAnImageIsRefused() {
        assertNull(boundedJpeg("<html>Sign in</html>".toByteArray()))
        assertNull(boundedJpeg(ByteArray(0)))
    }

    private fun image(
        width: Int,
        height: Int,
    ): ByteArray {
        val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
        return out.toByteArray()
    }

    private companion object {
        const val AWAIT_MS = 5_000L
        const val POLL_MS = 100L
        const val PNG_QUALITY = 100
    }
}
