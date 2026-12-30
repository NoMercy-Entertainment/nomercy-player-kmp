// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.libass.GovernorOptions
import tv.nomercy.libass.LibassEngineOptions
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AuthConfig
import tv.nomercy.player.core.ports.AuthHeaderValue
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SERVER = "https://example.com"
private const val SCRIPT = "$SERVER/show/full.ass"
private const val SIGNS = "$SERVER/show/signs.ass"
private const val LIST_PATH = "/show/fonts/fonts.json"
private const val MANIFEST = "$SERVER$LIST_PATH"
private const val FACE = "$SERVER/show/fonts/face.ttf"
private const val SEGMENT = "$SERVER/show/segment.ts"
private const val OK = 200
private const val FILES = """["face.ttf"]"""
private const val FAMILY = SKELETON_FONT
private const val MISSING = "libass:font/missing"

private class FontEpisode(
	override val fontUrls: List<String>,
) : VideoPlaylistItem {
	override val id = "episode"
	override val url = "$SERVER/show/video.m3u8"
	override val title = "Episode"
	override val durationSeconds = 120.0
	override val progress: WatchProgress? = null
}

private class FontSession(
	scope: TestScope,
	options: LibassEngineOptions,
	answer: suspend (String) -> FetchResponse,
) {
	val sent = mutableListOf<Pair<String, String?>>()
	val warnings = mutableListOf<PlayerErrorEvent>()
	val renderer = RecordingRenderer()
	val plugin = AssSubtitlesPlugin(renderer, options = options)
	val player =
		ComposedPlayer(
			backend = null,
			fetcher = { url, request ->
				sent += url to request.headers["Authorization"]
				answer(url)
			},
		)

	init {
		plugin.dispatcher = StandardTestDispatcher(scope.testScheduler)
	}

	suspend fun start(config: PlayerConfig) {
		player.setup(config)
		player.on(CoreEvents.Warning) { warnings += it }
		player.on(CoreEvents.PluginWarning) { warnings += it }
		player.addPlugin(plugin)
	}

	fun select(url: String) {
		val track = SubtitleTrack("full", "en", "Full", format = "ass", url = url)
		player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = listOf(track)))
		player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
	}
}

private suspend fun TestScope.withFonts(
	config: PlayerConfig = PlayerConfig(baseUrl = SERVER),
	options: LibassEngineOptions = LibassEngineOptions(),
	answer: suspend (String) -> FetchResponse,
	check: suspend FontSession.() -> Unit,
) {
	val session = FontSession(this, options, answer)
	try {
		session.start(config)
		session.check()
	} finally {
		session.plugin.dispose()
		runCurrent()
	}
}

private fun faceBytes(name: String = FAMILY) = fontWithNames(name, name)

private fun response(
	url: String,
	manifest: String = FILES,
) = when (url.substringBefore('?')) {
	SCRIPT, SIGNS -> FetchResponse(OK, body = skeletonAss())
	MANIFEST -> FetchResponse(OK, body = manifest)
	FACE -> FetchResponse(OK, bytes = faceBytes())
	SEGMENT -> FetchResponse(OK, body = "video")
	else -> FetchResponse(404)
}

class SubtitleFontsTest {
	// subtitles/font-fetch-uses-player-pipeline
	@Test
	fun theManifestAndFontCarryThePlayersRewriteAndAuthorization() =
		runTest {
			val auth =
				AuthConfig(
					bearerToken = AuthHeaderValue.Literal("sample"),
					mediaOrigins = { listOf(SERVER) },
					transformUrl = { url -> "$url?signed" },
				)
			withFonts(PlayerConfig(baseUrl = SERVER, auth = auth), answer = { response(it) }) {
				assertTrue(plugin.load(SCRIPT, MANIFEST))
				assertTrue("$MANIFEST?signed" to "Bearer sample" in sent)
				assertTrue("$FACE?signed" to "Bearer sample" in sent)
				assertContentEquals(faceBytes(), renderer.fonts.values.single())
			}
		}

	// subtitles/font-urls-resolved-like-tracks
	@Test
	fun aServerRelativeManifestAndItsChildReachTheMediaServer() =
		runTest {
			withFonts(answer = { response(it) }) {
				assertTrue(plugin.load(SCRIPT, LIST_PATH))
				assertEquals(setOf(SCRIPT, MANIFEST, FACE), sent.map { it.first }.toSet())
				assertContentEquals(faceBytes(), renderer.fonts.values.single())
			}
		}

	// subtitles/item-fonts-list-used
	@Test
	fun anEpisodeWithoutAManifestSuppliesItsOwnFace() =
		runTest {
			withFonts(answer = { response(it) }) {
				player.queue(listOf(FontEpisode(listOf(FACE))))
				select(SCRIPT)
				runCurrent()
				assertEquals(skeletonAss(), renderer.content)
				assertContentEquals(faceBytes(), renderer.fonts.values.single())
			}
		}

	// subtitles/loaded-fonts-report-file-names
	@Test
	fun theHostGetsTheFilenameWithoutTheSignatureOrFamilyAlias() =
		runTest {
			withFonts(answer = { response(it, """["face.ttf?key=one"]""") }) {
				assertTrue(plugin.load(SCRIPT, MANIFEST))
				assertContentEquals(faceBytes(), renderer.fonts.values.single())
				assertEquals(listOf("face.ttf"), plugin.fonts())
			}
		}

	// subtitles/fonts-kept-across-track-change
	@Test
	fun changingTracksAndTurningCaptionsOffReusesTheSignedFace() =
		runTest {
			var signature = 0
			withFonts(answer = { response(it, """["face.ttf?key=$signature"]""") }) {
				for (track in listOf(SCRIPT, SIGNS, SCRIPT)) {
					signature++
					assertTrue(plugin.load(track, MANIFEST))
					assertContentEquals(faceBytes(), renderer.fonts.values.single())
					if (track == SIGNS) plugin.clear()
				}
				assertEquals(listOf("$FACE?key=1"), sent.map { it.first }.filter { it.startsWith(FACE) })
			}
		}

	// subtitles/font-warning-only-real-shortfall
	@Test
	fun aPendingFaceIsOnlyReportedMissingAfterItFails() =
		runTest {
			val pending = CompletableDeferred<Unit>()
			withFonts(answer = { url ->
				if (url == FACE) {
					pending.await()
					FetchResponse(404)
				} else {
					response(url)
				}
			}) {
				val loading = async { plugin.load(SCRIPT, MANIFEST) }
				runCurrent()
				assertTrue(sent.any { it.first == FACE })
				assertTrue(warnings.none { it.code == MISSING })
				pending.complete(Unit)
				assertTrue(loading.await())
				assertTrue(warnings.any { it.code == MISSING })
			}
		}

	// subtitles/missing-font-log-lists-used-only
	@Test
	fun onlyFamiliesUsedByDialogueAppearInTheMissingFontReport() =
		runTest {
			val original = skeletonAss()
			val style = original.lineSequence().first { it.startsWith("Style:") }
			val unused = style.replace("Skeleton,", "Unused,").replace(FAMILY, "Hidden Face")
			val script = original.replace(style, "$style\n$unused")
			withFonts(answer = { url ->
				if (url == SCRIPT) FetchResponse(OK, body = script) else response(url, "[]")
			}) {
				assertTrue(plugin.load(SCRIPT, MANIFEST))
				val reports = warnings.filter { it.code == MISSING }.joinToString()
				assertTrue(FAMILY in reports, reports)
				assertTrue("Hidden Face" !in reports, reports)
			}
		}

	// subtitles/new-font-not-evicted
	@Test
	fun aFullCacheKeepsTheCurrentFaceWhenItReplacesTheOldOne() =
		runTest {
			val options = LibassEngineOptions(GovernorOptions(maxFontBytes = faceBytes().size))
			val old = FACE.replace("face.ttf", "past.ttf")
			withFonts(options = options, answer = { url ->
				when (url) {
					old -> FetchResponse(OK, bytes = faceBytes("Previous Face"))
					"$MANIFEST?old" -> FetchResponse(OK, body = """["past.ttf"]""")
					else -> response(url)
				}
			}) {
				assertTrue(plugin.load(SIGNS, "$MANIFEST?old"))
				assertContentEquals(faceBytes("Previous Face"), renderer.fonts.values.single())
				assertTrue(plugin.load(SCRIPT, MANIFEST))
				plugin.clear()
				assertTrue(plugin.load(SCRIPT, MANIFEST))
				assertContentEquals(faceBytes(), renderer.fonts.values.single())
				assertEquals(1, sent.count { it.first == FACE })
			}
		}

	// subtitles/font-requests-limited
	@Test
	fun thirtyFacesShareTwoSlotsAndLeaveVideoFreeToLoad() =
		runTest {
			val files = (1..30).map { "face$it.ttf" }
			val manifest = files.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
			val gate = CompletableDeferred<Unit>()
			var active = 0
			var peak = 0
			withFonts(answer = { url ->
				if (url.endsWith(".ttf")) {
					peak = maxOf(peak, ++active)
					gate.await()
					active--
					FetchResponse(OK, bytes = faceBytes(url.substringAfterLast('/')))
				} else {
					response(url, manifest)
				}
			}) {
				val load = async { plugin.load(SCRIPT, MANIFEST) }
				runCurrent()
				assertTrue(active in 1..2)
				val video = async { player.fetch(SEGMENT, FetchOptions()) }
				runCurrent()
				assertTrue(video.isCompleted)
				assertEquals("video", video.await().body)
				gate.complete(Unit)
				assertTrue(load.await())
				assertTrue(peak <= 2)
				assertEquals(files.sorted(), plugin.fonts().sorted())
			}
		}
}
