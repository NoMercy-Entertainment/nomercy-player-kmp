// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssSize
import tv.nomercy.libass.EventTrackRenderer
import tv.nomercy.libass.TrackEvent
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val FILE = "https://media.example.test/film/eng.full.ass"
private const val PARTS = "https://media.example.test/film/eng.full.ass/parts"
private const val SCRIPT = "[Script Info]\n[Events]\nDialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,line"
private const val HEADER_TEXT =
	"[V4+ Styles]\\nFormat: Name, Fontname, Fontsize\\nStyle: Default,Arial,20\\n\\n" +
		"[Events]\\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\\n"

/**
 * A styled track with `windows` is read in parts, as the web plugin reads it: the
 * header once, then only the lines near the position. The whole file is the
 * fallback, and only within the size limit.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SubtitleWindowsTest {
	@Test
	fun feedsEveryWindowOfTheSharedCases() =
		runTest {
			for (case in Json.parseToJsonElement(SHARED_WINDOW_CASES).jsonArray) {
				for (window in case.jsonObject.getValue("windows").jsonArray) {
					val from =
						window.jsonObject
							.getValue("from")
							.jsonPrimitive.long
					val answer = window.jsonObject.getValue("answer").jsonObject
					val server = Server()
					server.window(from, versioned(answer, "v1"))
					val session = open(server, at = from)

					assertEquals(listOf(PARTS, "$PARTS?from=$from"), server.asked, "$case")
					assertEquals(
						events(answer),
						session.renderer.held.values
							.toList(),
						"$case",
					)
					session.close()
				}
			}
		}

	@Test
	fun playingOnAsksTheNextWindowBeforeItsEndAndDropsWhatIsPast() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 10_000, more = true, line(1, 1_000), line(2, 4_800)))
			server.window(10_000, window(10_000, to = 20_000, more = false, line(3, 12_000)))
			val session = open(server)

			session.time(4_999)
			assertEquals(2, server.asked.size, "asked before the lead was reached")
			session.time(5_000)

			assertEquals("$PARTS?from=10000", server.asked.last())
			assertEquals(setOf(2, 3), session.renderer.held.keys)
			session.close()
		}

	@Test
	fun aSeekOutsideAsksAtTheNewPlaceAndDrawsOnceWhilePaused() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 60_000, more = true, line(1, 1_000)))
			server.window(300_000, window(300_000, to = 360_000, more = false, line(9, 301_000)))
			val session = open(server)
			val drawn = session.drawn

			session.seek(300_000)

			assertEquals("$PARTS?from=300000", server.asked.last())
			assertEquals(setOf(9), session.renderer.held.keys)
			assertEquals(drawn + 1, session.drawn)
			session.close()
		}

	@Test
	fun aSeekInsideTheHeldTimeAsksNothing() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 60_000, more = true, line(1, 1_000)))
			val session = open(server)

			session.seek(20_000)

			assertEquals(2, server.asked.size)
			session.close()
		}

	@Test
	fun aLateAnswerIsThrownAway() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 10_000, more = true, line(1, 1_000)))
			server.window(60_000, window(60_000, to = 70_000, more = false, line(6, 61_000)))
			server.window(300_000, window(300_000, to = 360_000, more = false, line(9, 301_000)))
			val late = server.hold("$PARTS?from=60000")
			val session = open(server)

			// runCurrent only: letting virtual time pass would time the held request out.
			session.player.emit(CoreEvents.Seek, SeekPosition(60.0))
			runCurrent()
			session.player.emit(CoreEvents.Seek, SeekPosition(300.0))
			runCurrent()
			assertEquals(setOf(9), session.renderer.held.keys)
			late.complete(Unit)
			advanceUntilIdle()

			assertEquals(setOf(9), session.renderer.held.keys)
			assertEquals(emptyList(), session.told)
			session.close()
		}

	@Test
	fun aChangedVersionReadsTheHeaderAgain() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 60_000, more = true, line(1, 1_000)))
			server.window(300_000, window(300_000, to = 360_000, more = false, line(9, 301_000), version = "v2"))
			val session = open(server)
			server.header(version = "v2")

			session.seek(300_000)

			assertEquals(listOf(PARTS, "$PARTS?from=300000"), server.asked.takeLast(2))
			assertEquals(2, session.renderer.headers)
			assertEquals(setOf(9), session.renderer.held.keys)
			assertEquals(emptyList(), session.told)
			session.close()
		}

	@Test
	fun aVersionThatKeepsChangingFallsBackToTheWholeFile() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 60_000, more = true, line(1, 1_000), version = "v7"))
			val session = open(server)

			assertEquals(listOf("whole-file"), session.told)
			assertEquals(1, session.renderer.wholeFiles)
			session.close()
		}

	@Test
	fun aFailedHeaderTakesTheWholeFileAndTellsItWithACode() =
		runTest {
			val server = Server()
			server.answers.remove(PARTS)
			val session = open(server)

			assertEquals(listOf("whole-file"), session.told)
			assertEquals(listOf("video:subtitles/windows-failed"), session.codes)
			assertEquals(1, session.renderer.wholeFiles)
			assertEquals(FILE, session.plugin.subtitle())
			session.close()
		}

	@Test
	fun aFailedFirstWindowTakesTheWholeFileInsideTheLimit() =
		runTest {
			val session = open(Server())

			assertEquals(1, session.renderer.headers)
			assertEquals(1, session.renderer.wholeFiles)
			assertEquals(listOf("whole-file"), session.told)
			session.close()
		}

	@Test
	fun aWindowThatFailsDuringPlaybackTakesTheWholeFile() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 10_000, more = true, line(1, 1_000)))
			val session = open(server)

			session.time(6_000)

			assertEquals(1, session.renderer.wholeFiles)
			assertEquals(listOf("whole-file"), session.told)
			session.close()
		}

	@Test
	fun aFileOverTheLimitIsNotReadAndTheFilmGoesOn() =
		runTest {
			val session = open(Server(), limit = 1_000)

			assertEquals(0, session.renderer.wholeFiles)
			assertEquals(false, FILE in session.server.asked)
			assertEquals(listOf("too-large"), session.told)
			assertEquals(listOf("video:subtitles/windows-failed", "video:subtitles/too-large"), session.codes)
			assertEquals(1_000L, session.facts.last()["limitBytes"])
			assertNull(session.plugin.subtitle())
			session.close()
		}

	@Test
	fun overTheLimitDuringPlaybackKeepsTheHeldLinesAndKeepsAsking() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 10_000, more = true, line(1, 1_000)))
			val session = open(server, limit = 1_000)

			session.time(6_000)
			assertEquals(setOf(1), session.renderer.held.keys)
			val asked = server.asked.size
			session.time(9_000)
			assertEquals(asked, server.asked.size, "asked again within ten seconds of a failure")
			session.time(16_000)
			assertEquals(asked + 1, server.asked.size)
			session.seek(17_000)
			assertEquals(asked + 2, server.asked.size, "a seek tries at once")
			assertEquals(listOf("too-large"), session.told)
			assertEquals(FILE, session.plugin.subtitle())
			session.close()
		}

	@Test
	fun aFileWhoseSizeWasNeverToldIsMeasuredBeforeTheEngineGetsIt() =
		runTest {
			val server = Server()
			server.answers.remove(PARTS)
			val session = open(server, limit = 10)

			assertEquals(listOf("whole-file", "too-large"), session.told)
			assertEquals("video:subtitles/too-large", session.codes.last())
			assertEquals(SCRIPT.length.toLong(), session.facts.last()["sizeBytes"])
			assertEquals(0, session.renderer.wholeFiles)
			assertNull(session.plugin.subtitle())
			session.close()
		}

	@Test
	fun aWholeFileOverTheDeviceBudgetIsNeverAskedForInFull() =
		runTest {
			val server = Server()
			server.ranges = true
			val session = open(server, windows = null, limit = 10, budget = 20)

			assertEquals(listOf("video:subtitles/too-large"), session.codes)
			assertEquals(SCRIPT.length.toLong(), session.facts.single()["sizeBytes"])
			assertEquals(20L, session.facts.single()["limitBytes"])
			assertEquals(0, server.fullReads)
			assertEquals(0, session.renderer.wholeFiles)
			assertNull(session.plugin.subtitle())
			session.close()
		}

	@Test
	fun aServerWithoutRangesIsMeasuredBeforeTheEngineGetsTheFile() =
		runTest {
			val server = Server()
			val session = open(server, windows = null, limit = 10, budget = 20)

			assertEquals(listOf("video:subtitles/too-large"), session.codes)
			assertEquals(listOf(FILE), server.asked)
			assertEquals(0, session.renderer.wholeFiles)
			session.close()
		}

	@Test
	fun aWholeAnswerToTheRangeRequestIsRefusedWithOrWithoutAContentLength() =
		runTest {
			for (headers in listOf(emptyMap(), mapOf("content-length" to SCRIPT.length.toString()))) {
				val server = Server()
				server.headers = headers
				val session = open(server, windows = null, limit = 10, budget = 20)

				assertEquals(listOf("video:subtitles/too-large"), session.codes, "$headers")
				assertEquals(SCRIPT.length.toLong(), session.facts.single()["sizeBytes"], "$headers")
				assertEquals(0, session.renderer.wholeFiles, "$headers")
				session.close()
			}
		}

	// ktor reports a body that did not fit as an IOException with the memory failure as its cause.
	@Test
	fun aWholeAnswerThatDidNotFitTheDeviceIsToldAsTooLargeAndAskedOnce() =
		runTest {
			val server = Server()
			server.failure = IllegalStateException("Java heap space", failedAllocation())
			val session = open(server, windows = null, limit = 10, budget = 20)

			assertEquals(listOf("video:subtitles/too-large"), session.codes)
			assertEquals(listOf(FILE), server.asked)
			assertNull(session.plugin.subtitle())
			session.close()
		}

	@Test
	fun aFileInsideTheFloorLoadsHoweverSmallTheDeviceIs() =
		runTest {
			val server = Server()
			server.ranges = true
			val session = open(server, windows = null, budget = 1)

			assertEquals(1, server.fullReads)
			assertEquals(1, session.renderer.wholeFiles)
			assertEquals(emptyList(), session.codes)
			session.close()
		}

	@Test
	fun aLineThatIsNeverOnScreenIsNotGivenToTheEngine() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 60_000, more = false, line(1, 1_000, lasts = 0), line(2, 2_000)))
			val session = open(server)

			assertEquals(setOf(2), session.renderer.held.keys)
			assertEquals(emptyList(), session.told)
			session.close()
		}

	@Test
	fun anotherItemTriesTheWindowsAgain() =
		runTest {
			val server = Server()
			val session = open(server)
			server.window(0, window(0, to = 60_000, more = false, line(1, 1_000)))

			session.select(null)
			session.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			session.select(0)

			assertEquals(setOf(1), session.renderer.held.keys)
			session.close()
		}

	@Test
	fun aTrackWithoutWindowsIsReadWholeAsBefore() =
		runTest {
			val server = Server()
			val session = open(server, windows = null)

			assertEquals(listOf(FILE), server.asked)
			assertEquals(1, session.renderer.wholeFiles)
			assertEquals(emptyList(), session.told)
			session.close()
		}

	@Test
	fun loadingTheListedUrlByHandUsesItsWindows() =
		runTest {
			val server = Server()
			server.window(0, window(0, to = 60_000, more = false, line(1, 1_000)))
			val session = open(server)
			session.select(null)

			session.plugin.subtitle(FILE)

			assertEquals(setOf(1), session.renderer.held.keys)
			assertEquals(false, FILE in server.asked)
			session.close()
		}

	private suspend fun TestScope.open(
		server: Server,
		at: Long = 0,
		limit: Long? = null,
		windows: String? = PARTS,
		budget: Long? = null,
	): Session {
		val player = ComposedPlayer(backend = null, fetcher = { url, opts -> server.answer(url, opts) })
		val renderer = WindowRenderer()
		val plugin = AssSubtitlesPlugin(renderer).also { it.dispatcher = StandardTestDispatcher(testScheduler) }
		budget?.let { plugin.deviceBudgetBytes = it }
		val session = Session(this, player, plugin, renderer, server)
		player.setup(PlayerConfig())
		player.addPlugin(plugin, limit?.let { SubtitleOptions(wholeFileLimitBytes = it) })
		plugin.onFrameInvalidated = { session.drawn++ }
		player.on(CoreEvents.Warning) { event ->
			session.codes += event.code
			session.facts += event.context
			event.context["fallback"]?.let { session.told += it as String }
		}
		val track =
			SubtitleTrack(id = "en", language = "en", label = "English", format = "ass", url = FILE, windows = windows)
		player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = listOf(track)))
		if (at > 0) player.emit(CoreEvents.Time, TimeUpdate(at / 1000.0, 0.0, 0.0))
		session.select(0)
		return session
	}

	private class Session(
		val scope: TestScope,
		val player: ComposedPlayer,
		val plugin: AssSubtitlesPlugin,
		val renderer: WindowRenderer,
		val server: Server,
	) {
		var drawn: Int = 0
		val told: MutableList<String> = mutableListOf()
		val codes: MutableList<String> = mutableListOf()
		val facts: MutableList<Map<String, Any?>> = mutableListOf()

		fun select(index: Int?) {
			player.emit(CoreEvents.Subtitle, SubtitlePayload(track = index?.toDouble()))
			scope.advanceUntilIdle()
		}

		fun time(ms: Long) {
			player.emit(CoreEvents.Time, TimeUpdate(ms / 1000.0, 0.0, 0.0))
			scope.advanceUntilIdle()
		}

		fun seek(ms: Long) {
			player.emit(CoreEvents.Seek, SeekPosition(ms / 1000.0))
			scope.advanceUntilIdle()
		}

		fun close() {
			plugin.dispose()
			scope.advanceUntilIdle()
		}
	}

	private class Server {
		val answers: MutableMap<String, String> = mutableMapOf(FILE to SCRIPT)
		val asked: MutableList<String> = mutableListOf()
		private val held = mutableMapOf<String, CompletableDeferred<Unit>>()

		init {
			header()
		}

		fun header(version: String = "v1") {
			answers[PARTS] =
				"""{"contract":1,"version":"$version","header":"$HEADER_TEXT","duration_ms":900000,""" +
				""""events":2,"skipped_lines":0,"bytes":4000}"""
		}

		fun window(
			from: Long,
			body: String,
		) {
			answers["$PARTS?from=$from"] = body
		}

		fun hold(url: String): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { held[url] = it }

		var ranges: Boolean = false
		var fullReads: Int = 0
		var headers: Map<String, String> = emptyMap()
		var failure: Throwable? = null

		suspend fun answer(
			url: String,
			opts: FetchOptions,
		): FetchResponse {
			val body = answers[url]
			held[url]?.await()
			val isRanged: Boolean = ranges && "Range" in opts.headers
			if (isRanged && body != null) {
				return FetchResponse(206, mapOf("content-range" to "bytes 0-0/${body.length}"), body.take(1))
			}
			asked += url
			if (url == FILE) fullReads++
			failure?.takeIf { url == FILE }?.let { throw it }
			if (body == null) return FetchResponse(status = 404, body = "{}")
			return FetchResponse(status = 200, headers = headers, body = body)
		}
	}

	private class WindowRenderer :
		AssRenderer,
		EventTrackRenderer {
		val held: LinkedHashMap<Int, TrackEvent> = LinkedHashMap()
		var headers: Int = 0
		var wholeFiles: Int = 0

		override fun loadHeader(header: ByteArray) {
			headers++
			held.clear()
		}

		override fun addEvents(events: List<TrackEvent>) {
			events.forEach { held.getOrPut(it.number) { it } }
		}

		override fun dropEventsBefore(positionMs: Long) {
			held.values.removeAll { it.startMs + it.durationMs < positionMs }
		}

		override fun clearEvents() {
			held.clear()
		}

		override fun loadTrack(assContent: String) {
			// The engine blanks the renderer with an empty track.
			if (assContent.isNotEmpty()) wholeFiles++
			held.clear()
		}

		override fun addFont(
			name: String,
			data: ByteArray,
		): Unit = Unit

		override fun clearFonts(): Unit = Unit

		override fun storageSize(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun storageSize(): AssSize? = null

		override fun frameSize(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun render(timeMillis: Long): AssFrame? = null

		override fun release(): Unit = Unit
	}
}

private fun line(
	number: Int,
	start: Long,
	lasts: Long = 2_000,
): String = """{"number":$number,"start_ms":$start,"duration_ms":$lasts,"data":"$number,0,Default,,0,0,0,,text"}"""

private fun window(
	from: Long,
	to: Long,
	more: Boolean,
	vararg lines: String,
	version: String = "v1",
): String =
	"""{"contract":1,"version":"$version","from_ms":$from,"to_ms":$to,"more":$more,"over_cap":false,""" +
		""""events":[${lines.joinToString(",")}]}"""

private fun versioned(
	answer: JsonObject,
	version: String,
): String {
	val fields: Map<String, JsonElement> = answer + ("version" to JsonPrimitive(version))
	return JsonObject(fields).toString()
}

private fun events(answer: JsonObject): List<TrackEvent> =
	answer.getValue("events").jsonArray.map { element ->
		val event = element.jsonObject
		TrackEvent(
			event.getValue("number").jsonPrimitive.int,
			event.getValue("start_ms").jsonPrimitive.long,
			event.getValue("duration_ms").jsonPrimitive.long,
			event.getValue("data").jsonPrimitive.content,
		)
	}
