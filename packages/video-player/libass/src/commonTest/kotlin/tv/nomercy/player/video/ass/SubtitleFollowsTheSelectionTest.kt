// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The overlay follows the SELECTION, in both directions.
 *
 * Turning captions off and turning them back on are one mechanism, and only the
 * teardown half was wired: the plugin was handed a file when the ITEM changed,
 * so switching back to a styled track after switching away from it did nothing
 * at all and stayed dark until the queue moved on. Stoney found it immediately —
 * "after turning it off it will not turn back on again and requires a playlist
 * item switch before it functions again."
 *
 * Which means the plugin has to resolve the selection itself rather than wait to
 * be handed a url. It caches the track list from `subtitles` and reads the index
 * off `subtitle`, both of which core already emits.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SubtitleFollowsTheSelectionTest {

    @Test
    fun choosingTheStyledTrackAgainBringsItBack() = runTest {
        assertEquals(ASS_URL, selectionAfter(1, null, 1))
    }

    @Test
    fun choosingTheWebvttTrackTakesTheStyledOneDown() = runTest {
        assertNull(selectionAfter(1, 0), "a WebVTT selection left the styled track drawn")
    }

    @Test
    fun turningCaptionsOffTakesItDown() = runTest {
        assertNull(selectionAfter(1, null))
    }

    private suspend fun TestScope.selectionAfter(vararg indices: Int?): String? {
        val player = ComposedPlayer(backend = null, fetcher = { _, _ -> FetchResponse(status = 200, body = SCRIPT) })
        val plugin = LibassPlugin(RecordingRenderer()).also { it.dispatcher = StandardTestDispatcher(testScheduler) }
        player.setup(PlayerConfig())
        player.addPlugin(plugin)
        player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = TRACKS))
        for (index in indices) {
            player.emit(CoreEvents.Subtitle, SubtitlePayload(track = index?.toDouble()))
        }
        advanceUntilIdle()
        return plugin.subtitle().also { plugin.dispose() }
    }

    private companion object {
        const val SCRIPT = "[Script Info]\n[Events]\nDialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,line"
        const val ASS_URL = "https://media.example.test/show/1/signs.ass"

        val TRACKS: List<Any?> = listOf(
            SubtitleTrack(id = "en-vtt", language = "en", label = "English", format = "vtt", url = "https://media.example.test/show/1/en.vtt"),
            SubtitleTrack(id = "en-ass", language = "en", label = "English (Full)", format = "ass", url = ASS_URL),
        )
    }
}
