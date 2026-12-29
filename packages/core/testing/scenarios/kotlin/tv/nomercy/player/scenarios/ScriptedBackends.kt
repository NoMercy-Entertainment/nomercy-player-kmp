// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.scenarios

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import tv.nomercy.player.core.InternalPlayerApi
import tv.nomercy.player.core.events.LevelSwitchedPayload
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.marked
import tv.nomercy.player.core.ports.scriptedEngineFailure
import tv.nomercy.player.core.ports.tellScriptedDamage
import tv.nomercy.player.testing.FakeAudioBackend
import tv.nomercy.player.testing.FakeVideoBackend

private const val ITEM_SECONDS = 100.0
private const val PIECE_SECONDS = 6.0
private const val FIRST_STEP_SECONDS = 0.04
private const val MILLIS_PER_SECOND = 1000.0
private val LASTING: Set<String> = setOf("playlist", "empty_playlist", "sound")

/** The failure a step tells of, or null when the step is something else. */
internal fun factOf(step: JsonObject): Fact? = step.text("what")?.let { Fact(it, step.number("status")?.toInt() ?: 0) }

/** A native engine; with `holdsFirstItem` the first item gets no data until a step says so. */
internal class ScriptedEngine(
	private val scope: CoroutineScope,
	private val engine: Engine,
	private var holdsFirstItem: Boolean,
) {
	val opened: MutableList<String> = mutableListOf()
	val server: ScenarioServer = ScenarioServer()
	var fire: (String, Any?) -> Unit = { event, _ -> error("No backend carries $event") }

	/** Told the sound languages of each stream that loads. */
	var sound: (List<String>) -> Unit = {}

	private var position: Double = 0.0
	private var isReady: Boolean = false
	private var isWanted: Boolean = false
	private var isSlowHeld: Boolean = true

	// A damaged source fails on every load of it; a lost line or a damaged place only once.
	private val lasting: MutableMap<String, Said> = mutableMapOf()

	fun load(
		url: String,
		opts: LoadOptions,
	) {
		opened += url
		position = opts.startPositionMs / MILLIS_PER_SECOND
		isReady = false
		isWanted = opts.autoplay
		val item: JsonObject? = scenarioItemAt(url)
		sound(item?.strings("sound").orEmpty())
		fire(CanonicalBackendEvent.LOAD_START, null)
		val said: Said? = lasting[url]
		val isHeld: Boolean = holdsFirstItem || (isSlowHeld && item?.text("slow") == "true")
		if (said != null || !isHeld) {
			scope.launch {
				yield()
				if (said == null) arrive() else report(said)
			}
		}
	}

	private fun arrive() {
		if (isReady || opened.isEmpty()) return
		isReady = true
		fire(CanonicalBackendEvent.DURATION_CHANGE, null)
		fire(CanonicalBackendEvent.LOADED_METADATA, null)
		// A real engine reports the place it resumed at.
		if (position > 0.0) fire(CanonicalBackendEvent.TIME_UPDATE, null)
		fire(CanonicalBackendEvent.CAN_PLAY, null)
		if (isWanted) start()
	}

	// A real engine reports the playhead moving once something comes out.
	private fun start() {
		fire(CanonicalBackendEvent.PLAYING, null)
		time(position + FIRST_STEP_SECONDS)
	}

	fun play() {
		isWanted = true
		fire(CanonicalBackendEvent.PLAY, null)
		if (isReady) start() else fire(CanonicalBackendEvent.WAITING, null)
	}

	fun pause() {
		if (!isWanted) return
		isWanted = false
		fire(CanonicalBackendEvent.PAUSE, null)
	}

	fun stop() {
		isWanted = false
		position = 0.0
	}

	fun time(): Double = position

	fun time(seconds: Double) {
		position = seconds
		fire(CanonicalBackendEvent.TIME_UPDATE, null)
	}

	fun duration(): Double = if (isReady) ITEM_SECONDS else 0.0

	fun state(): BackendState = if (isReady) BackendState.READY else BackendState.IDLE

	fun tell(step: JsonObject) {
		when (val said = step.text("engine")) {
			"ready" -> {
				holdsFirstItem = false
				isSlowHeld = false
				arrive()
			}
			"time" -> time(requireNotNull(step.number("seconds")))
			"ended" -> {
				isWanted = false
				position = ITEM_SECONDS
				fire(CanonicalBackendEvent.ENDED, null)
			}
			"quality" ->
				fire(
					CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED,
					LevelSwitchedPayload(requireNotNull(step.number("level"))),
				)
			"playing" -> fire(CanonicalBackendEvent.PLAYING, null)
			"waiting" -> fire(CanonicalBackendEvent.WAITING, null)
			"stalled" -> fire(CanonicalBackendEvent.STALLED, null)
			"fails" -> fail(step)
			else -> error("This engine cannot do $said")
		}
	}

	private fun fail(step: JsonObject) {
		val fact: Fact = requireNotNull(factOf(step)) { "A failure says what fails" }
		val said: Said = requireNotNull(engine.says[fact]) { "${engine.name} has no entry for $fact" }
		if (fact.what in LASTING) lasting[opened.last()] = said
		report(said)
	}

	@OptIn(InternalPlayerApi::class)
	private fun report(said: Said) {
		if (said.isPlayedOver) {
			tellScriptedDamage(fire, position, said.part)
			return
		}
		if (said.isAfterReady && !isReady) {
			isReady = true
			fire(CanonicalBackendEvent.LOADED_METADATA, null)
			fire(CanonicalBackendEvent.CAN_PLAY, null)
		}
		val lost: ClosedFloatingPointRange<Double>? =
			if (said.isPieceLost) position..(position + PIECE_SECONDS) else null
		fire(
			CanonicalBackendEvent.ERROR,
			scriptedEngineFailure(said.word, said.status, said.reason, said.part).marked(said.isFinal, lost),
		)
	}
}

internal class ScriptedVideoBackend(
	private val engine: ScriptedEngine,
) : FakeVideoBackend() {
	init {
		engine.fire = ::fire
		// A new stream starts on its own first sound track, as a real engine does.
		engine.sound = { languages ->
			audio = languages.mapIndexed { index, language -> AudioTrack("audio-$index", language, language) }
			chosenAudio = null
		}
	}

	override val reportsPlayingBeforeOutput: Boolean = true

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	): Unit = engine.load(url, opts)

	override suspend fun play(): Unit = engine.play()

	override fun pause(): Unit = engine.pause()

	override fun stop(): Unit = engine.stop()

	override fun currentTime(): Double = engine.time()

	override fun currentTime(seconds: Double): Unit = engine.time(seconds)

	override fun duration(): Double = engine.duration()

	override fun state(): BackendState = engine.state()
}

internal class ScriptedAudioBackend(
	private val engine: ScriptedEngine,
) : FakeAudioBackend() {
	init {
		engine.fire = ::fire
	}

	override val reportsPlayingBeforeOutput: Boolean = true

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	): Unit = engine.load(url, opts)

	override suspend fun play(): Unit = engine.play()

	override fun pause(): Unit = engine.pause()

	override fun stop(): Unit = engine.stop()

	override fun currentTime(): Double = engine.time()

	override fun currentTime(seconds: Double): Unit = engine.time(seconds)

	override fun duration(): Double = engine.duration()

	override fun state(): BackendState = engine.state()
}
