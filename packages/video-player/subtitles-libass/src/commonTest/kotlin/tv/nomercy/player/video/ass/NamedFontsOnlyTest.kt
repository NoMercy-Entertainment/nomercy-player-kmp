// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchResponse
import kotlin.test.Test
import kotlin.test.assertEquals

// A fonts.json that lists each font's families lets the plugin fetch only the
// fonts the track names (nomercy-player-web#11: 31 fonts delayed a cast start).
// A manifest without families keeps fetching every font.
class NamedFontsOnlyTest {
    @Test
    fun aManifestWithFamiliesFetchesOnlyTheFontsTheTrackNames(): TestResult =
        runTest {
            val manifest = """[
            {"file":"negotiate.ttf","family":["Negotiate Free"]},
            {"file":"unused.ttf","family":["Unused Font"]},
            {"file":"arialuni.ttf","family":["Arial Unicode MS"]}
        ]"""
            assertEquals(listOf("$FONTS/negotiate.ttf"), fontRequests(manifest))
        }

    @Test
    fun aManifestWithoutFamiliesStillFetchesEveryFont(): TestResult =
        runTest {
            val manifest = """[{"file":"negotiate.ttf"},{"file":"unused.ttf"}]"""
            assertEquals(listOf("$FONTS/negotiate.ttf", "$FONTS/unused.ttf"), fontRequests(manifest))
        }

    private suspend fun fontRequests(manifest: String): List<String> {
        val requested: MutableList<String> = mutableListOf()
        val player =
            ComposedPlayer(
                backend = null,
                fetcher = { url, _ ->
                    when (url) {
                        SUBTITLE -> FetchResponse(status = OK, body = RAIL_ASS)
                        MANIFEST -> FetchResponse(status = OK, body = manifest)
                        else -> {
                            requested += url
                            FetchResponse(status = OK, bytes = fontWithNames("Font", "Font"))
                        }
                    }
                },
            )
        player.setup(PlayerConfig())
        val plugin = SubtitlePlugin(RecordingRenderer(), null)
        player.addPlugin(plugin)

        plugin.load(SUBTITLE, MANIFEST)

        return requested
    }

    private companion object {
        const val OK = 200
        const val FONTS = "https://media.example.test/show/1/fonts"
        const val SUBTITLE = "https://media.example.test/show/1/rail.ass"
        const val MANIFEST = "$FONTS/fonts.json"
    }
}
