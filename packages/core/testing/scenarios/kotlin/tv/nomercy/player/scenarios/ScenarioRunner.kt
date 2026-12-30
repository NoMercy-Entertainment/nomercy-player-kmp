// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.scenarios

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.core.controllers.AuthController
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.errors.part
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.CastTarget
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SubtitleCueChange
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.player.VolumeState
import tv.nomercy.player.core.ports.CastSender
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import kotlin.math.roundToInt

private const val SETTLE_TURNS = 10
private const val SETTLE_MILLIS = 10L
private const val MILLIS = 1000
private const val NOT_FOUND = 404
private const val OK = 200
private val FAILURE_EVENTS = listOf("error", "itemFailed")
private const val WARNING = "warning"
private val TOLD_WHILE_OPENING: Set<String> = (FAILURE_EVENTS + WARNING).toSet()
private const val QUEUE = "queue"
private const val VALUE = "value"
private const val ITEMS = "items"
private const val NAME = "name"
private const val SECONDS = "seconds"
internal const val SEEK_STEP = "seekStep"

// A playing clock runs on with real time, and by no more than this past the last report.
private const val CLOCK_CARRY_SECONDS = 0.75
private val WAITING: Set<BufferState> = setOf(BufferState.LOADING, BufferState.STALLED)

/** What every subtitle file of a scenario item says. */
private const val WORDS = "WEBVTT\n\n00:00:00.000 --> 00:01:00.000\nThese are the words.\n"

private const val BROKEN_WORDS = "<html><body>Something went wrong.</body></html>"
private const val LATE_MS = 5000L

/** The made-up sign-in of a scenario with `setup.signedIn`. */
private const val SIGN_IN = "made-up-sign-in"
private const val SIGN_IN_HEADER = "Authorization"

/** A server that has the subtitle files and nothing else, so no scenario reaches the network. */
internal class ScenarioServer : Fetcher {
	val asked: MutableList<Pair<String, Boolean>> = mutableListOf()

	override suspend fun fetch(
		url: String,
		opts: FetchOptions,
	): FetchResponse {
		asked += url to (opts.headers[SIGN_IN_HEADER] == "Bearer $SIGN_IN")
		val served: String? = servedOf(url)
		if (served == "never") awaitCancellation()
		if (served == "late") delay(LATE_MS)
		return if (url.endsWith(".vtt") && served != "missing") {
			FetchResponse(status = OK, body = if (served == "broken") BROKEN_WORDS else WORDS)
		} else {
			FetchResponse(status = NOT_FOUND)
		}
	}
}

/** The host's sign-in: it goes with every request the player routes through it. */
private class SignIn : AuthController() {
	override suspend fun signRequest(
		url: String,
		request: FetchOptions,
	): FetchOptions = request.copy(headers = request.headers + (SIGN_IN_HEADER to "Bearer $SIGN_IN"))
}

/** Another screen that takes what it is handed, so only a refusal can stop a hand-over. */
internal val otherScreen: CastSender =
	object : CastSender {
		override suspend fun transfer(
			target: CastTarget,
			item: PlaylistItem?,
			position: Double,
		): Boolean = true

		override suspend fun reclaim(): Double? = null
	}

/** What one player library adds to the steps every player has. */
internal class ScenarioPlayer(
	val player: ComposedPlayer,
	val item: (JsonObject) -> PlaylistItem,
	val subtitle: suspend (Int) -> Unit = { error("This player has no subtitles") },
	val cycleSubtitles: suspend () -> Unit = { error("This player has no subtitles") },
	val crossfadeTo: suspend (PlaylistItem) -> Unit = { error("This player has no crossfade") },
	val playSegment: suspend (Double) -> Unit = { error("This player has no segments") },
)

private class Told(
	val name: String,
	val data: Any?,
)

private data class Words(
	val words: String,
	val cues: Int,
)

/** What an expectation can name in an event: a cue is read by its words. */
private fun heardData(data: Any?): Any? =
	if (data is SubtitleCueChange) Words(data.cues.joinToString(" ") { it.plainText }, data.cues.size) else data

private class Run(
	private val test: TestScope,
	private val scope: CoroutineScope,
	private val built: ScenarioPlayer,
	private val engine: ScriptedEngine,
	private val scenario: Scenario,
	private val crashes: MutableList<String>,
) {
	private val player: ComposedPlayer = built.player
	private val told: MutableList<Told> = mutableListOf()

	private fun items(ids: List<String>): List<PlaylistItem> = ids.map { built.item(scenarioItem(it)) }

	private fun settle() {
		repeat(SETTLE_TURNS) {
			test.runCurrent()
			test.advanceTimeBy(SETTLE_MILLIS)
		}
	}

	private fun act(work: suspend () -> Unit) {
		scope.launch { work() }
		settle()
	}

	fun play(): List<String> {
		val (early, later) = scenario.steps.partition { it.text("before_ready") == "true" }
		var isStepping = early.isNotEmpty()
		// A viewer sees a failure or a warning of the opening too; the rest starts at the first step.
		player.onAll { name, data ->
			if (isStepping || name in TOLD_WHILE_OPENING) told += Told(name, heardData(data))
		}

		act {
			if (scenario.isSignedIn) player.auth(SignIn())
			player.setup(scenario.seekStep?.let { PlayerConfig(seekStep = it) } ?: PlayerConfig())
			player.queue(items(scenario.queue))
			early.forEach { step -> scope.launch { call(step) } }
			player.ready().await()
		}
		isStepping = true

		// The firehose does not carry before* events, here as on web.
		scenario.events
			.mapNotNull { it.text(NAME) }
			.filter { it.startsWith("before") }
			.toSet()
			.forEach { name -> player.on(EventKey<BeforeEvent<*>>(name)) { event -> told += Told(name, event.data) } }

		later.forEach(::step)

		return wrongs()
	}

	private fun step(step: JsonObject) {
		val seconds: Double? = step.number("wait_seconds")
		val refused: String? = step.text("refuse")
		when {
			seconds != null -> {
				test.advanceTimeBy((seconds * MILLIS).toLong())
				settle()
			}
			refused != null ->
				player.on(EventKey<BeforeEvent<*>>(refused)) { event -> event.preventDefault() }
			step.text("engine") != null -> {
				engine.tell(step)
				settle()
			}
			else -> act { call(step) }
		}
	}

	private suspend fun call(step: JsonObject) {
		val value: Double? = step.number(VALUE)
		when (val name = step.text("call")) {
			"play" -> player.play()
			"togglePlayback" -> player.togglePlayback()
			"pause" -> player.pause()
			"stop" -> player.stop()
			"next" -> player.next()
			"previous" -> player.previous()
			"nextChapter" -> player.nextChapter()
			"mute" -> player.mute()
			"unmute" -> player.unmute()
			"time" -> player.time(requireNotNull(value))
			"volume" -> player.volume(requireNotNull(value).toInt())
			"playbackRate" -> player.playbackRate(requireNotNull(value))
			QUEUE -> player.queue(items(step.strings(ITEMS)))
			// `cast` is the only other screen a scenario names so far.
			"transferTo" -> player.transferTo(CastTarget(id = "cast", name = "cast"))
			"subtitle" -> built.subtitle(requireNotNull(value).toInt())
			"cycleSubtitles" -> built.cycleSubtitles()
			"audioTrack" -> player.audioTrack(requireNotNull(value).toInt())
			"restart" -> player.restart()
			SEEK_STEP -> player.seekStep(requireNotNull(value))
			"rewind" -> if (value == null) player.rewind() else player.rewind(value)
			"forward" -> if (value == null) player.forward() else player.forward(value)
			"previousChapter" -> player.previousChapter()
			"seekToIndex" -> player.seekToIndex(requireNotNull(value).toInt())
			"item" -> player.item(requireNotNull(step.text(VALUE)))
			"load" -> player.load(items(step.strings(ITEMS)).first())
			"queueAppend" -> player.queueAppend(items(step.strings(ITEMS)), optionsOf(step))
			"queueInsert" -> player.queueInsert(items(step.strings(ITEMS)), requireNotNull(value).toInt(), optionsOf(step))
			"queueRemove" -> player.queueRemove(requireNotNull(step.text(VALUE)), optionsOf(step))
			"repeatState" -> player.repeatState(RepeatState.fromToken(requireNotNull(step.text(VALUE))))
			"dispose" -> player.dispose()
			"crossfadeTo" -> built.crossfadeTo(items(step.strings(ITEMS)).first())
			"playSegment" -> built.playSegment(requireNotNull(value))
			else -> error("This runner has no call $name")
		}
	}

	private fun wrongs(): List<String> {
		val wrong: MutableList<String> = mutableListOf()
		val heard = Heard(told)
		if (scenario.steps.any { factOf(it) != null }) wrong += heard.failureCounts()
		heard.missing(scenario.events)?.let { wrong += it }
		val names: Set<String> = told.map { it.name }.toSet()
		scenario.never.filter { it in names }.forEach { wrong += "\"$it\" came and should not" }
		scenario.error?.let { heard.wrongFailure("error", it, FAILURE_EVENTS)?.let(wrong::add) }
		scenario.warning?.let { heard.wrongFailure(WARNING, it, listOf(WARNING))?.let(wrong::add) }
		wrong += wrongState()
		wrongOpened()?.let { wrong += it }
		wrongAsked()?.let { wrong += it }
		wrong += crashes
		return wrong
	}

	private fun now(key: String): String =
		when (key) {
			"playing" -> (player.playState() == PlayState.PLAYING).toString()
			"item" -> player.item()?.id.toString()
			SECONDS -> player.time().toString()
			"volume" -> player.volume().toString()
			"muted" -> (player.volumeState() == VolumeState.MUTED).toString()
			"rate" -> player.playbackRate().toString()
			SEEK_STEP -> player.seekStep().toString()
			QUEUE -> player.queue().joinToString(",") { it.id }
			"duration" -> player.duration().toString()
			"chapters" -> player.chapters().size.toString()
			"cues" -> cuesShowing().toString()
			"subtitle" -> player.subtitle()?.label ?: "off"
			"audio" -> player.audioTrack()?.language ?: "off"
			"subtitles" -> player.subtitles().joinToString(",") { it.label }
			"chapterTitles" -> player.chapters().joinToString(",") { it.title }
			"waiting" -> (player.bufferState() in WAITING).toString()
			else -> error("This runner has no state $key")
		}

	/** How many cues the player last said are showing. */
	private fun cuesShowing(): Int = (told.lastOrNull { it.name == "subtitleCue" }?.data as? Words)?.cues ?: 0

	/** The fields of the current item that the app itself put there. */
	private fun wrongFields(): List<String> {
		val wanted: JsonObject = scenario.state["fields"] as? JsonObject ?: return emptyList()
		val source: JsonObject? = (player.item() as? ScenarioSource)?.source
		return wanted.keys.mapNotNull { field ->
			val actual: String? = source?.text(field)
			if (actual == wanted.text(field)) null else "fields.$field should be ${wanted.text(field)}, is $actual"
		}
	}

	private fun wrongState(): List<String> =
		wrongFields() +
			(scenario.state.keys - "fields").mapNotNull { key ->
				val expected: String =
					if (scenario.state[key] is JsonArray) {
						scenario.state.strings(key).joinToString(",")
					} else {
						scenario.state.text(key).orEmpty()
					}
				val actual: String = now(key)
				if (holds(key, expected, actual)) null else "$key should be $expected, is ${shown(key, actual)}"
			}

	private fun wrongOpened(): String? {
		val expected: List<String> = scenario.opened ?: return null
		val wanted: List<String> = expected.map { scenarioItem(it).text("url").orEmpty() }
		return if (wanted == engine.opened) null else "should have opened $wanted, opened ${engine.opened}"
	}

	private fun wrongAsked(): String? {
		val wanted: List<Pair<String, Boolean>> = scenario.asked ?: return null
		val asked: List<Pair<String, Boolean>> = engine.server.asked
		return if (wanted == asked) null else "should have asked ${said(wanted)}, asked ${said(asked)}"
	}

	private fun said(requests: List<Pair<String, Boolean>>): List<String> =
		requests.map { (address, isSignedIn) -> if (isSignedIn) "$address signed in" else address }
}

private fun optionsOf(step: JsonObject): ActionOptions =
	ActionOptions(source = step.text("source"), silent = step.text("silent") == "true")

private fun holds(
	key: String,
	expected: String,
	actual: String,
): Boolean {
	val wanted: Double = expected.toDoubleOrNull() ?: return actual == expected
	val found: Double = actual.toDoubleOrNull() ?: return false
	return if (key == SECONDS) found - wanted in 0.0..CLOCK_CARRY_SECONDS else found == wanted
}

// The running clock differs between two runs, so a wrong place is said in whole seconds.
private fun shown(
	key: String,
	actual: String,
): String = if (key == SECONDS) actual.toDouble().roundToInt().toString() else actual

/** What the player told in one run, held against what a scenario expects. */
private class Heard(
	private val told: List<Told>,
) {
	fun failureCounts(): List<String> {
		if (told.none { it.name in FAILURE_EVENTS }) return emptyList()
		return FAILURE_EVENTS.mapNotNull { name ->
			val count = told.count { it.name == name }
			if (count != 1) "$name came $count times for one failure" else null
		}
	}

	private fun fits(
		expected: JsonObject,
		one: Told,
	): Boolean {
		if (expected.text(NAME) != one.name) return false
		val wanted = expected["with"] as? JsonObject ?: return true
		return wanted.all { (key, value) -> carries(one.data, key, value.jsonPrimitive.content) }
	}

	// A payload is a data class, and no platform in common code reads a property by its name.
	private fun carries(
		data: Any?,
		key: String,
		value: String,
	): Boolean {
		val written: String = Regex("[( ]$key=([^,)]*)").find(data.toString())?.groupValues?.get(1) ?: return false
		val number: Double = value.toDoubleOrNull() ?: return written == value
		return written.toDoubleOrNull() == number
	}

	fun missing(events: List<JsonObject>): String? {
		var from = 0
		for (expected in events) {
			val at: Int = (from until told.size).firstOrNull { fits(expected, told[it]) } ?: -1
			if (at < 0) {
				val name: String = expected.text(NAME).orEmpty()
				val same: String = told.filter { it.name == name }.joinToString { it.data.toString() }
				return "event $expected did not come in order; \"$name\" came with [$same]"
			}
			from = at + 1
		}
		return null
	}

	private fun failureOf(one: Told): String {
		val data: Any? = one.data
		if (data is ItemFailed) {
			return failure(data.error.code, data.error.context["reason"] as? String, data.error.part?.id)
		}
		val event = data as? PlayerErrorEvent ?: return data.toString()
		return failure(event.code, event.reason?.id, event.context["part"] as? String ?: event.part?.id)
	}

	private fun failure(
		code: String?,
		reason: String?,
		part: String?,
	): String = "$code / $reason / $part"

	fun wrongFailure(
		label: String,
		expected: JsonObject,
		names: List<String>,
	): String? {
		val wanted: String = failure(expected.text("code"), expected.text("reason"), expected.text("part"))
		val found: List<String> = told.filter { it.name in names }.map(::failureOf)
		return if (wanted in found) null else "$label should be $wanted, got $found"
	}
}

/** A step that says when or how the first item loads, so it has no data before that step. */
private fun decidesTheFirstItem(step: JsonObject): Boolean =
	step.text("engine") == "ready" || step.text("what") == "playlist" || step.text("what") == "empty_playlist"

/** Every way in which the player did not keep the promise; an empty list is a pass. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.runScenario(
	scenario: Scenario,
	says: Engine,
	build: (ScriptedEngine, CoroutineScope) -> ScenarioPlayer,
): List<String> {
	val crashes: MutableList<String> = mutableListOf()
	val job = SupervisorJob()
	val scope =
		CoroutineScope(
			coroutineContext + job + CoroutineExceptionHandler { _, cause -> crashes += "crashed: $cause" },
		)
	val engine = ScriptedEngine(scope, says, scenario.steps.any(::decidesTheFirstItem))
	val built: ScenarioPlayer = build(engine, scope)
	return try {
		Run(this, scope, built, engine, scenario, crashes).play()
	} finally {
		scope.cancel()
	}
}

/**
 * Controls run on every engine. Failures run on each engine that can report them.
 * Other scenarios run once.
 */
private fun enginesFor(scenario: Scenario): List<Engine> {
	val facts: List<Fact> = scenario.steps.mapNotNull(::factOf)
	if (facts.isEmpty() && !scenario.id.startsWith("controls/")) return listOf(Engine.EXO)
	val engines = Engine.entries.filter { engine -> facts.all { it in engine.says } }
	if (facts.any { it.what == "playlist" }) {
		check(engines.size == Engine.entries.size) { "Missing engine for ${scenario.id}" }
	}
	return engines
}

/** All scenarios of one player, against what is known to be wrong. */
internal fun TestScope.checkScenarios(
	player: String,
	knownBugs: Map<String, List<String>>,
	abilities: Set<String> = SCRIPTED_ENGINE,
	build: (ScriptedEngine, CoroutineScope) -> ScenarioPlayer,
) {
	val scenarios: List<Scenario> = scenariosFor(player)
	check(scenarios.isNotEmpty() && scenarios.size == lockedCount(player)) {
		"${scenarios.size} scenarios for $player, the lock says ${lockedCount(player)}"
	}
	val gone: Set<String> = knownBugs.keys.map { it.substringBefore(' ') }.toSet() - scenarios.map { it.id }.toSet()
	check(gone.isEmpty()) { "known bugs of scenarios that are gone: $gone" }

	val report: List<String> =
		scenarios.filter { it.runsWith(abilities) }.flatMap { scenario ->
			enginesFor(scenario)
				.mapNotNull { engine ->
					val label = "${scenario.id} ${engine.name}"
					val wrongs: List<String> = runScenario(scenario, engine, build)
					val known: List<String> = knownBugs[label] ?: knownBugs[scenario.id].orEmpty()
					if (wrongs == known) null else "$label\n    ${wrongs.ifEmpty { listOf("passes now") }.joinToString("\n    ")}"
				}
		}
	check(report.isEmpty()) { "${report.size} scenario runs differ:\n" + report.joinToString("\n") }
}
