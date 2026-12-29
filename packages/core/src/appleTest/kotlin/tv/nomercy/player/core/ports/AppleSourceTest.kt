// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.writeToFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlow/index.m3u8\n"
private const val EMPTY = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-ENDLIST\n"
private const val FULL = "#EXTM3U\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST\n"

class AppleSourceTest {
	@Test
	fun anEmptyPlaylistFailsBeforeTheAssetCanReadItAgain() =
		runTest {
			val backend = AVPlayerVideoBackend()
			val asked = mutableListOf<String>()
			val failures = mutableListOf<Any?>()
			val address = "https://example.com/film.m3u8"
			backend.playlistReader = { url, _ ->
				asked += url
				EMPTY
			}
			backend.assetLoader = { _, _ -> error("second load") }
			backend.on(CanonicalBackendEvent.ERROR) { failures += it }
			try {
				backend.load(address, LoadOptions())
				assertEquals(listOf(address), asked)
				assertEquals(emptyPlaylistFailure(), failures.single())
			} finally {
				backend.release()
			}
		}

	@Test
	fun aMasterIsAsEmptyAsItsFirstStream() =
		runTest {
			val asked = mutableListOf<String>()
			val master = "https://host.test/film/master.m3u8"
			val empty =
				playlistIsEmpty(master) { url ->
					asked += url
					if (url == master) MASTER else EMPTY
				}

			assertTrue(empty)
			assertEquals(listOf(master, "https://host.test/film/low/index.m3u8"), asked)
			assertFalse(playlistIsEmpty(master) { url -> if (url == master) MASTER else FULL })
			val alternatives = MASTER + "#EXT-X-STREAM-INF:BANDWIDTH=2\nhigh/index.m3u8\n"
			assertFalse(playlistIsEmpty(master) { url -> if (url == master) alternatives else EMPTY })
			assertFalse(playlistIsEmpty(master) { null })
		}

	@OptIn(ExperimentalForeignApi::class)
	@Suppress("CAST_NEVER_SUCCEEDS")
	@Test
	fun aPartOfAFileIsRead() =
		runTest {
			val path: String = NSTemporaryDirectory() + "apple-source-test.bin"
			(("0123456789") as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
			val url: NSURL = NSURL.fileURLWithPath(path)

			assertEquals("2345", appleSourceBytes(url, emptyMap(), 2L, 4)?.decodeToString())
			assertEquals("89", appleSourceBytes(url, emptyMap(), 8L, 4)?.decodeToString())
			assertNull(appleSourceBytes(url, emptyMap(), 10L, 4))
		}
}
