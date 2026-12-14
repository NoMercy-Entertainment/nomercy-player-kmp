// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit

// The address a car opens a cover at.
//
// Android's Bluetooth stack does not send the cover it finds in the session.
// It opens the cover's address from its own process and sends what it reads,
// and Android Auto does the same for every row it lists. This provider is the
// address they can open: it fetches the real image with the same client and
// the same token as the notification's own bitmap, and hands back a small
// JPEG file.
//
// Exported, because the reader is another process and a provider that is not
// exported has its address dropped before it reaches the car. Read-only, and
// it answers only for keys [ArtworkLinks] handed out, so what another app can
// read here is a cover this app already put on the lock screen.
public class NoMercyArtworkProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        // Reading only: any other mode has no key to open.
        val key: String? = uri.pathSegments.singleOrNull()?.takeIf { mode == "r" }
        val cacheDir: File? = context?.cacheDir
        val file: File? = if (key != null && cacheDir != null) SystemArtwork.fileFor(cacheDir, key) else null
        return ParcelFileDescriptor.open(
            file ?: throw FileNotFoundException("No cover to read at $uri"),
            ParcelFileDescriptor.MODE_READ_ONLY,
        )
    }

    // Covers only, and only through openFile.
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

// The one set of cover links of the process.
//
// Android builds the provider with no place to pass anything in, and the
// session that publishes the links is built somewhere else again, so what they
// share sits here: the same forced-static seam as the browse tree and the
// artwork headers beside it.
internal object SystemArtwork {
    private const val AUTHORITY_SUFFIX = ".nomercy-artwork"
    private const val CACHE_FOLDER = "nomercy-artwork"

    // A car waits on its own thread for a cover; past this it draws its
    // placeholder and moves on.
    private const val FETCH_TIMEOUT_S = 15L
    private const val MAX_BYTES = 16L * 1024 * 1024

    private val links = ArtworkLinks()

    // Built on first use, off the main thread: by then every interceptor the
    // app installs at startup is in place.
    private val client: OkHttpClient by lazy {
        SharedHttpClient.derive {
            addInterceptor(artworkHeaderInterceptor)
            callTimeout(FETCH_TIMEOUT_S, TimeUnit.SECONDS)
        }
    }

    @Volatile
    private var files: ArtworkFiles? = null

    // The folder comes from the provider that is asking: Android can build it
    // before anything else in the process has run.
    private fun filesIn(cacheDir: File): ArtworkFiles =
        files ?: synchronized(this) {
            files ?: ArtworkFiles(File(cacheDir, CACHE_FOLDER), ::fetch, ::boundedJpeg).also { files = it }
        }

    // The same value the manifest gives the provider.
    private fun authority(): String? =
        if (PlatformEnvironment.isInstalled()) {
            PlatformEnvironment.requireContext().androidContext.packageName + AUTHORITY_SUFFIX
        } else {
            null
        }

    fun linkFor(url: String?): String? = links.linkFor(url, authority())

    fun fileFor(
        cacheDir: File,
        key: String,
    ): File? = filesIn(cacheDir).fileFor(key) { links.urlFor(key) }

    private fun fetch(url: String): ByteArray? =
        runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                response.body?.takeIf { body -> response.isSuccessful && body.contentLength() <= MAX_BYTES }?.bytes()
            }
        }.onFailure { failure ->
            android.util.Log.w("NoMercyArtwork", "cover not fetched: ${failure.message}")
        }.getOrNull()
}

private const val MAX_EDGE_PX = 720
private const val JPEG_QUALITY = 90

// Any image the phone can read, as a JPEG no longer than [maxEdge] on its long
// side. Null for anything that is not an image.
//
// A car screen draws a cover a few centimetres wide, and the Bluetooth stack
// decodes whatever it is handed in its own memory. An original of several
// thousand pixels costs that process tens of megabytes for nothing.
internal fun boundedJpeg(
    bytes: ByteArray,
    maxEdge: Int = MAX_EDGE_PX,
): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val longestSource: Int = maxOf(bounds.outWidth, bounds.outHeight)

    var sample = 1
    while (longestSource / (sample * 2) >= maxEdge) sample *= 2
    val decoded: Bitmap? =
        if (longestSource <= 0) {
            null
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    return decoded?.let { bitmap -> bitmap.shrunkTo(maxEdge).toJpegAndRecycle(alsoRecycle = bitmap) }
}

private fun Bitmap.shrunkTo(maxEdge: Int): Bitmap {
    val longest: Int = maxOf(width, height)
    if (longest <= maxEdge) return this
    return Bitmap.createScaledBitmap(
        this,
        (width * maxEdge / longest).coerceAtLeast(1),
        (height * maxEdge / longest).coerceAtLeast(1),
        true,
    )
}

private fun Bitmap.toJpegAndRecycle(alsoRecycle: Bitmap): ByteArray? {
    val out = ByteArrayOutputStream()
    val written: Boolean = compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
    if (alsoRecycle !== this) alsoRecycle.recycle()
    recycle()
    return out.toByteArray().takeIf { written && it.isNotEmpty() }
}
