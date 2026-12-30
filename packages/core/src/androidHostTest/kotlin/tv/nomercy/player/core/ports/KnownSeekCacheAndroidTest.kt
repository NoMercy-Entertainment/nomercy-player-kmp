// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SHARED = "/shared.ts"
private const val MARKER = "/after.ts"
private const val PREFIX = 376
private const val LENGTH = 940

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownSeekCacheAndroidTest : PlaylistRig() {
	private val content = ByteArray(LENGTH) { index -> (index % 251).toByte() }
	private val upstream = OkHttpDataSource.Factory(engineHttpClient(AuthHeaders()) {})
	private val cache = SeekPrefetcher(ApplicationProvider.getApplicationContext(), upstream)

	@AfterTest
	fun stopPrefetching() = cache.release()

	private fun bytesFrom(start: Int): MockResponse {
		val end = if (start == 0) PREFIX else LENGTH
		return MockResponse()
			.setResponseCode(206)
			.setHeader("Content-Range", "bytes $start-${end - 1}/$LENGTH")
			.setBody(Buffer().write(content, start, end - start))
	}

	private suspend fun CoroutineScope.warmPrefix() {
		val film =
			"#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nblocked.ts\n" +
				"#EXTINF:2,\n#EXT-X-BYTERANGE:$PREFIX@0\n$SHARED\n#EXTINF:2,\n$MARKER\n#EXT-X-ENDLIST\n"
		serve { path ->
			when (path) {
				INDEX -> MockResponse().setBody(film)
				SHARED -> bytesFrom(if (requests.count { it.path == SHARED } == 1) 0 else PREFIX)
				MARKER -> MockResponse().setBody("end")
				else -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
			}
		}
		open()
		until { video.exoPlayer.currentManifest is HlsManifest }
		val manifest = video.exoPlayer.currentManifest
		require(manifest is HlsManifest)
		cache.prefetch(manifest, null, 2.1, 3.8)
		// The writer starts the next piece only after committing the previous one.
		until { requests.any { it.path == MARKER } }
		assertEquals(listOf("bytes=0-375"), ranges())
	}

	private fun ranges(): List<String?> = requests.filter { it.path == SHARED }.map { it.getHeader("Range") }

	private fun read(spec: DataSpec): ByteArray =
		DataSourceInputStream(cache.playback.createDataSource(), spec).use { it.readBytes() }

	private fun pieceUri(): Uri = Uri.parse(server.url(SHARED).toString())

	// line/unknown-length
	@Test
	fun aChunkedResponsePlaysThroughTheFinalByte() {
		serve { MockResponse().setChunkedBody(Buffer().write(content), 37) }
		assertContentEquals(content, read(DataSpec(pieceUri())))
	}

	// line/gzip
	@Test
	fun aCompressedResponseIsReadPastItsCompressedLength() {
		val body = Buffer()
		GZIPOutputStream(body.outputStream()).use { it.write(content) }
		serve { MockResponse().setHeader("Content-Encoding", "gzip").setBody(body) }
		val spec =
			DataSpec
				.Builder()
				.setUri(pieceUri())
				.setFlags(DataSpec.FLAG_ALLOW_GZIP)
				.build()
		assertContentEquals(content, read(spec))
	}

	// line/range-ignored
	@Test
	fun aFullResponseToARangeRequestStartsAtTheRequestedOffset() {
		serve { MockResponse().setBody(Buffer().write(content)) }
		val result = read(DataSpec(pieceUri(), 188, 376))
		assertEquals("bytes=188-563", requests.single().getHeader("Range"))
		assertContentEquals(content.copyOfRange(188, 564), result)
	}

	// line/cache-hit
	@Test
	fun anAlreadyCachedPlaylistIsReadWithoutAnotherManifestRequest() {
		val film = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\n$MARKER\n#EXT-X-ENDLIST\n"
		serve { MockResponse().setBody(film) }
		val url = server.url(INDEX).toString()
		val spec = DataSpec(Uri.parse(url))
		val writer =
			CacheDataSource
				.Factory()
				.setCache(disk)
				.setUpstreamDataSourceFactory(upstream)
				.createDataSourceForDownloading()
		CacheWriter(writer, spec, null, null).cache()
		val expected = film.encodeToByteArray()
		assertTrue(disk.isCached(url, 0, expected.size.toLong()))
		assertEquals(listOf(INDEX), requests.map { it.path })

		// Stay on this source. Beginning a new film deliberately discards the previous cache.
		assertContentEquals(expected, read(spec))
		assertEquals(listOf(INDEX), requests.map { it.path })
	}

	// line/partial-cache
	@Test
	fun aPartlyCachedFileOnlyAsksForItsMissingSuffix() =
		runBlocking {
			warmPrefix()
			val spec = DataSpec(pieceUri(), 0, LENGTH.toLong())
			assertContentEquals(content, read(spec))
			assertEquals(listOf("bytes=0-375", "bytes=376-939"), ranges())
		}
}
