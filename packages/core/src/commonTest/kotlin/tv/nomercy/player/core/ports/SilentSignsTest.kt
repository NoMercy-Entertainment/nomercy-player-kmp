// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.ReasonCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HEAD: String = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n"
private const val END: String = "#EXT-X-ENDLIST\n"

class SilentSignsTest {
	@Test
	fun aPlaylistWithPiecesCanStillGrowUntilItsEndMark() {
		val playlist = HEAD + "#EXTINF:2.0,\n000.m4s\n"
		assertTrue(isGrowingPlaylist(playlist))
		assertFalse(isGrowingPlaylist(playlist + END))
		assertFalse(isGrowingPlaylist("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nmedia.m3u8\n"))
	}

	@Test
	fun onlyAFinishedPlaylistWithoutAPieceIsEmpty() {
		assertTrue(isEmptyPlaylist(HEAD + END))
		assertFalse(isEmptyPlaylist(HEAD), "one without its end mark is still being made")
		assertFalse(isEmptyPlaylist(HEAD + "#EXTINF:2.0,\n000.m4s\n" + END))
		assertFalse(isEmptyPlaylist("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nmedia.m3u8\n"))
	}

	@Test
	fun bothFailuresWithoutASignAreFinal() {
		val failure = emptyPlaylistFailure()
		assertTrue(failure.isFinal)
		assertEquals("core:media/empty-playlist", failure.code)
		assertEquals(ReasonCode.SOURCE_CORRUPT, failure.reason)
		assertTrue(protectedFileFailure().isFinal)
	}
}
