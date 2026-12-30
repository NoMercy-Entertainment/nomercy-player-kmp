// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.libass.AssPlatformContext
import tv.nomercy.libass.AssRenderers
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal const val FULL_TRACK = "https://example.com/full.ass"
internal const val SIGN_TRACK = "https://example.com/sign.ass"
internal const val FONT_LIST = "https://example.com/fonts.json"
internal const val EPISODE_FACE = "https://example.com/episode.ttf"

internal class DesktopCaptions(
	scope: TestScope,
	selected: SubtitleTrack?,
	answer: suspend (String) -> FetchResponse,
) {
	val renderer = assertNotNull(AssRenderers.create(AssPlatformContext()), "Desktop libass is required")
	val plugin = AssSubtitlesPlugin(renderer)
	val player =
		object : ComposedPlayer(
			backend = null,
			fetcher = { url, _ -> answer(url) },
		) {
			override fun subtitle(): SubtitleTrack? = selected
		}
	val warnings = mutableListOf<PlayerErrorEvent>()
	val errors = mutableListOf<PlayerErrorEvent>()

	init {
		plugin.dispatcher = StandardTestDispatcher(scope.testScheduler)
		renderer.frameSize(1920, 1080)
	}

	suspend fun start() {
		player.setup(PlayerConfig())
		player.on(CoreEvents.Warning) { warnings += it }
		player.on(CoreEvents.PluginWarning) { warnings += it }
		player.on(CoreEvents.Error) { errors += it }
		player.queue(listOf(Episode))
		player.addPlugin(plugin)
	}

	fun hasInk(at: Long = INSIDE_CUE_MILLIS): Boolean =
		renderer
			.render(at)
			?.images
			.orEmpty()
			.any { image -> image.pixels.any { it.toInt() != 0 } }

	private object Episode : VideoPlaylistItem {
		override val id = "episode"
		override val url = "https://example.com/video.m3u8"
		override val title = "Episode"
		override val durationSeconds = 120.0
		override val progress: WatchProgress? = null
		override val fontManifestUrl = FONT_LIST
	}
}

internal suspend fun TestScope.withDesktopCaptions(
	selected: SubtitleTrack? = null,
	answer: suspend (String) -> FetchResponse,
	check: suspend DesktopCaptions.() -> Unit,
) {
	val captions = DesktopCaptions(this, selected, answer)
	try {
		captions.start()
		captions.check()
	} finally {
		captions.plugin.dispose()
		runCurrent()
	}
}

internal fun episodeAsset(url: String): FetchResponse =
	when (url) {
		FONT_LIST -> FetchResponse(200, body = """["episode.ttf"]""")
		EPISODE_FACE -> FetchResponse(200, bytes = railFontBytes())
		FULL_TRACK -> FetchResponse(200, body = skeletonAss("Negotiate Free"))
		else -> FetchResponse(404)
	}

class SubtitleFontsJvmTest {
	// subtitles/font-fetch-failure-reported
	@Test
	fun failedAndEmptyFacesAreNamedWhileFallbackGlyphsRemainVisible() =
		runTest {
			for (failure in listOf(FetchResponse(404), FetchResponse(200, bytes = byteArrayOf()))) {
				withDesktopCaptions(answer = { url -> if (url == EPISODE_FACE) failure else episodeAsset(url) }) {
					assertTrue(plugin.load(FULL_TRACK, FONT_LIST))
					assertTrue(plugin.fonts().isEmpty())
					assertTrue(hasInk())
					assertTrue(warnings.any { "episode.ttf" in it.toString() }, warnings.toString())
					assertTrue(errors.isEmpty())
				}
			}
		}

	// subtitles/corrupt-ass-does-not-crash
	@Test
	fun aBrokenTrackWarnsWithoutStoppingTheItemOrTheNextCue() =
		runTest {
			val broken = skeletonAss().substringBefore("[V4+ Styles]") + "[Events]\nDialogue: 0,broken"
			withDesktopCaptions(answer = { url ->
				if (url == SIGN_TRACK) FetchResponse(200, body = broken) else episodeAsset(url)
			}) {
				assertFalse(plugin.load(SIGN_TRACK, null))
				assertNull(plugin.subtitle())
				assertTrue(warnings.any { it.code == "libass:track/invalid" }, warnings.toString())
				assertTrue(errors.isEmpty())
				assertEquals("episode", player.item()?.id)
				assertTrue(plugin.load(FULL_TRACK, FONT_LIST))
				assertTrue(hasInk())
			}
		}

	@Test
	fun aTrackWithoutDialogueIsEmptyAndNotBroken() =
		runTest {
			val empty = skeletonAss().substringBefore("Dialogue:")
			withDesktopCaptions(answer = { FetchResponse(200, body = empty) }) {
				assertTrue(plugin.load(SIGN_TRACK, null))
				assertFalse(hasInk())
				assertTrue(warnings.isEmpty(), warnings.toString())
				assertTrue(errors.isEmpty())
			}
		}
}
