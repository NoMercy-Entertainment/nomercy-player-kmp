// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.queue.AutoAdvancePlugin
import tv.nomercy.player.testing.FakeAudioBackend
import tv.nomercy.player.testing.TestItem

/**
 * An audio engine that records, in order, what the player asked of it, and that
 * can be told to be slow, to fail, or to report the end of a track.
 */
internal class GaplessEngine : FakeAudioBackend() {
	/** Every call that matters to a gap, in order. */
	val log: MutableList<String> = mutableListOf()

	/** The queue index the player had when [load] ran (the cursor moves before the media). */
	var cursorProbe: () -> Int = { -1 }

	var secondaryFailure: Throwable? = null

	/** While set, [crossfade] stays "running" until it is completed. */
	var fadeGate: CompletableDeferred<Unit>? = null

	/** While set, [load] suspends until it is completed (a slow network). */
	var loadGate: CompletableDeferred<Unit>? = null

	/** Scripted failures per track id; each load of that id consumes one. */
	val failures: MutableMap<String, ArrayDeque<EngineFailure?>> = mutableMapOf()

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		val id: String = url.substringAfterLast('/')
		log += "load:$id@${cursorProbe()}"
		loadGate?.await()
		val failure: EngineFailure? = failures[id]?.removeFirstOrNull()
		if (failure != null) {
			fire(CanonicalBackendEvent.ERROR, failure)
			return
		}
		super.load(url, opts)
	}

	override suspend fun loadSecondary(url: String) {
		log += "secondary:${url.substringAfterLast('/')}"
		secondaryFailure?.let { throw it }
		super.loadSecondary(url)
	}

	override suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
	) {
		log += "fade:$durationMs"
		super.crossfade(durationMs, curve)
		fadeGate?.await()
	}

	override fun disposeSecondary() {
		log += "dispose"
		super.disposeSecondary()
	}

	/** The engine reports a position, as it does several times a second. */
	fun tick(
		time: Double,
		duration: Double,
	) {
		currentTimeValue = time
		durationValue = duration
		fire(CanonicalBackendEvent.TIME_UPDATE)
	}

	/** The engine reports that the track reached its end. */
	fun end() {
		fire(CanonicalBackendEvent.ENDED)
	}

	fun loads(): List<String> = log.filter { it.startsWith("load:") }

	fun fades(): List<String> = log.filter { it.startsWith("fade:") }

	fun secondaries(): List<String> = log.filter { it.startsWith("secondary:") }
}

/** A player, its engine and the real [AutoAdvancePlugin], wired the way the app wires them. */
internal class GaplessRig(
	val scope: TestScope,
	val player: NMMusicPlayer,
	val engine: GaplessEngine,
) {
	var plugin: AutoAdvancePlugin? = null

	/** Lets everything the last call launched run. */
	fun settle() = scope.testScheduler.runCurrent()

	suspend fun register(opts: AutoAdvanceOptions) {
		plugin?.let { player.removePluginById(AutoAdvancePlugin.Manifest.id) }
		val fresh = AutoAdvancePlugin(player, opts)
		plugin = fresh
		player.addPlugin(fresh)
		settle()
	}

	/** Plays the first track and walks to [seconds] before its end, the way ticks arrive. */
	fun tickToRemaining(
		remaining: Double,
		duration: Double = 200.0,
	) {
		engine.tick(duration - remaining, duration)
		settle()
	}

	fun end() {
		engine.end()
		settle()
	}
}

internal suspend fun TestScope.gaplessRig(
	ids: List<String> = listOf("a", "b", "c"),
	opts: AutoAdvanceOptions? = AutoAdvanceOptions(),
	start: String = ids.first(),
	crossfadeSeconds: Double = 0.0,
	autoStart: Boolean = true,
): GaplessRig {
	val engine = GaplessEngine()
	val player = NMMusicPlayer(engine, engine, backgroundScope, id = "gapless-${ids.joinToString("")}")
	engine.cursorProbe = { player.index() }
	player.setup(PlayerConfig())
	player.ready().await()
	if (crossfadeSeconds > 0.0) player.configureCrossfade(crossfadeSeconds)
	player.queue(ids.map { TestItem(it) })
	val rig = GaplessRig(this, player, engine)
	if (opts != null) rig.register(opts)
	if (autoStart) player.playItem(start)
	rig.settle()
	return rig
}
