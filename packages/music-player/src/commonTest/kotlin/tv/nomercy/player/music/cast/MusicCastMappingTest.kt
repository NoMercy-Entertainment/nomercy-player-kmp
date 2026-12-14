// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.cast

import tv.nomercy.player.core.plugins.session.MediaImage
import tv.nomercy.player.core.plugins.session.MediaSessionMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MusicCastMappingTest {
    @Test
    fun musicMapsTitleArtistAlbumAndCoverTheWayAMusicTrackReceiverReadsThem() {
        val mapped =
            musicNowPlayingMetadata(
                MediaSessionMetadata(
                    title = "Track B",
                    artist = "Artist B",
                    album = "Mix",
                    artwork = listOf(MediaImage(src = "https://example.test/b.jpg")),
                ),
            )

        assertEquals("Track B", mapped.title)
        assertEquals("Artist B", mapped.extras["artist"])
        assertEquals("Mix", mapped.extras["albumName"])
        assertEquals(listOf(mapOf("url" to "https://example.test/b.jpg")), mapped.extras["images"])
    }

    @Test
    fun musicLeavesOutWhatTheTrackDoesNotHave() {
        val mapped = musicNowPlayingMetadata(MediaSessionMetadata(title = "Only a title"))

        assertEquals("Only a title", mapped.title)
        assertFalse(mapped.extras.containsKey("artist"))
        assertFalse(mapped.extras.containsKey("albumName"))
        assertFalse(mapped.extras.containsKey("images"))
    }
}
