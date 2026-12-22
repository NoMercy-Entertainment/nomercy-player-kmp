// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// A renderer that records the order it was called in.
//
// The first version of this file used a busy flag and asserted it was never set
// twice. It passed with no serialisation at all, and that is worth keeping
// rather than deleting: the renderer's methods do not suspend, so on a single
// test dispatcher nothing can run between a flag being set and cleared. The
// guard could not observe the bug it was written for.
//
// Record initial track installation and the subsequent font refreshes.
private class OrderingRenderer : AssRenderer {
	val calls: MutableList<String> = mutableListOf()

	override fun addFont(
		name: String,
		data: ByteArray,
	) {
		calls += "addFont:$name"
	}

	override fun clearFonts() {
		calls += "clearFonts"
	}

	override fun loadTrack(assContent: String) {
		calls += "loadTrack"
	}

	override fun storageSize(
		width: Int,
		height: Int,
	): Unit = Unit

	override fun storageSize(): AssSize? = null

	override fun frameSize(
		width: Int,
		height: Int,
	) {
		calls += "frameSize"
	}

	override fun render(timeMillis: Long): AssFrame? {
		calls += "render"
		return null
	}

	override fun release() = Unit
}

// libass is not reentrant, and the plugin is the only place that can order the
// calls into it. Each platform actual has its own lock; none of them can see
// that a font arriving from one coroutine is racing a track loading in another.
class SubtitleThreadSafetyTest {
	private fun host(beforeScript: suspend () -> Unit): ComposedPlayer =
		ComposedPlayer(
			backend = null,
			fetcher = { url, _ ->
				// Yields inside the fetch, which is where the plugin actually
				// suspends. Without this the whole load runs to completion before
				// anything else is scheduled and no interleaving is possible —
				// which is how the first version of this test passed on a bug.
				yield()
				when {
					url.endsWith(".ass") -> {
						beforeScript()
						FetchResponse(status = OK, body = ASS)
					}
					url.endsWith(".json") -> FetchResponse(status = OK, body = """["A.ttf"]""")
					else -> FetchResponse(status = OK, bytes = byteArrayOf(1, 2, 3))
				}
			},
		)

	private suspend fun plugin(
		renderer: AssRenderer,
		beforeScript: suspend () -> Unit = {},
	): AssSubtitlesPlugin {
		val player: ComposedPlayer = host(beforeScript)
		player.setup(PlayerConfig())
		return AssSubtitlesPlugin(renderer).also { player.addPlugin(it) }
	}

	@Test
	fun aFontArrivingDuringTheScriptFetchSurvivesInstallation() =
		runTest {
			val renderer = OrderingRenderer()
			val fetching = CompletableDeferred<Unit>()
			val resume = CompletableDeferred<Unit>()
			val subject =
				plugin(renderer) {
					fetching.complete(Unit)
					resume.await()
				}

			val loading = async { subject.load(SUBTITLE, MANIFEST) }
			fetching.await()
			subject.addFontLate("Late.ttf", byteArrayOf(9))
			resume.complete(Unit)
			assertTrue(loading.await())
			assertEquals(listOf("clearFonts", "addFont:Late", "loadTrack"), renderer.calls)
			assertEquals(listOf("Late.ttf"), subject.loadedFonts)
		}

	@Test
	fun concurrentLateFontsPreserveTheActiveTrack() =
		runTest {
			val renderer = OrderingRenderer()
			val subject: AssSubtitlesPlugin = plugin(renderer)

			coroutineScope {
				launch { subject.load(SUBTITLE, MANIFEST) }
				launch {
					repeat(REPEATS) {
						subject.addFontLate("Extra$it.ttf", byteArrayOf(it.toByte()))
						yield()
					}
				}
			}

			assertEquals(SUBTITLE, subject.subtitle())
			assertEquals(1, renderer.calls.count { it == "loadTrack" })
			assertEquals(REPEATS, renderer.calls.count { it.startsWith("addFont:Extra") })
		}

	@Test
	fun concurrentFontRegistrationsEachInvalidateTheFrameBeforeTheNextWrite() =
		runTest {
			val renderer = OrderingRenderer()
			val subject: AssSubtitlesPlugin = plugin(renderer)
			assertTrue(subject.load(SUBTITLE, MANIFEST))
			val before = renderer.calls.size
			subject.onFrameInvalidated = { renderer.calls += "invalidate" }

			coroutineScope {
				repeat(REPEATS) {
					launch { subject.addFontLate("Extra$it.ttf", byteArrayOf(it.toByte())) }
				}
			}

			val pairs = renderer.calls.drop(before).chunked(2)
			assertEquals(REPEATS, pairs.size)
			assertEquals(List(REPEATS) { "addFont:Extra$it" }.toSet(), pairs.map { it.first() }.toSet())
			assertTrue(pairs.all { it.last() == "invalidate" })
		}
}

private const val OK = 200
private const val REPEATS = 8
private const val SUBTITLE = "https://media.example.test/ep/rail.ass"
private const val MANIFEST = "https://media.example.test/ep/fonts.json"
private val ASS =
	"""
	[Script Info]
	Title: rail

	[V4+ Styles]
	Format: Name, Fontname
	Style: Default,Skeleton Sans

	[Events]
	Format: Layer, Start, End, Style, Text
	Dialogue: 0,0:00:01.00,0:00:03.00,Default,hello
	""".trimIndent()
