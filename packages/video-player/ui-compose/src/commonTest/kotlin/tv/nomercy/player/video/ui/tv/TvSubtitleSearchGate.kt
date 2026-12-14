// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.video.tv.TvTrack
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The subtitle list on a television offers a way to search online (issue 11).
 * A film with no subtitle track used to open an empty list with nothing to press.
 */
@OptIn(ExperimentalTestApi::class)
abstract class TvSubtitleSearchGate {
    private val strings = TvChromeStrings()
    private var searches: Int = 0
    private var chosen: String? = null

    private fun ComposeUiTest.open(tracks: List<TvTrack>) {
        setContent {
            TvSubtitleDialog(
                tracks = tracks,
                strings = strings,
                onSelect = { chosen = it },
                onSearchOnline = { searches += 1 },
            )
        }
        waitForIdle()
    }

    @Test
    fun aListWithNoTracksStillOffersTheSearchAndItTakesFocus() =
        runComposeUiTest {
            open(emptyList())

            onNodeWithContentDescription(strings.searchSubtitles).assertIsFocused()
        }

    @Test
    fun pressingTheSearchRowAsksTheHostToSearch() =
        runComposeUiTest {
            open(emptyList())

            onNodeWithContentDescription(strings.searchSubtitles).performKeyInput { pressKey(Key.DirectionCenter) }

            assertEquals(1, searches, "the search row did not reach searchSubtitlesOnline")
        }

    @Test
    fun theSearchRowSitsBesideTheTracksAndChoosingATrackIsUnchanged() =
        runComposeUiTest {
            open(listOf(TvTrack(id = "s1", label = "English", isCurrent = true)))

            onNodeWithContentDescription("English").performKeyInput { pressKey(Key.DirectionCenter) }
            onNodeWithContentDescription(strings.searchSubtitles).assertExists()

            assertEquals("s1", chosen)
            assertEquals(0, searches)
        }
}
