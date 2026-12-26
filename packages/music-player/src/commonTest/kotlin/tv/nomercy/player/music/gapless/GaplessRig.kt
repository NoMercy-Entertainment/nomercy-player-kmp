// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.CrossfadeCurve
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.EqualPowerCrossfader
import tv.nomercy.player.core.ports.GainSink
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.music.CrossfadeOptions
import tv.nomercy.player.music.NMMusicPlayer
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.queue.AutoAdvancePlugin
import tv.nomercy.player.testing.FakeAudioBackend
import tv.nomercy.player.testing.TestItem

/**
 * An audio engine that records, in order, what the player asked of it, and that
 * can be told to be slow, to fail, or to report the end of a track.
 */
internal open class GaplessEngine : FakeAudioBackend() {
	/** Every call that matters to a gap, in order. */
	val log: MutableList<String> = mutableListOf()

	/** The queue index the player had when [load] ran (the cursor moves before the media). */
	var cursorProbe: () -> Int = { -1 }

	var secondaryFailure: Throwable? = null

	/** False while the second track cannot sound yet: still loading, or its file is gone. */
	var secondaryIsReady: Boolean = true

	/** While set, [crossfade] stays "running" until it is completed. */
	var fadeGate: CompletableDeferred<Unit>? = null

	/** While set, [loadSecondary] suspends until it is completed. */
	var secondaryGate: CompletableDeferred<Unit>? = null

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
		secondaryGate?.await()
		secondaryFailure?.let { throw it }
		super.loadSecondary(url)
	}

	override fun secondaryReady(): Boolean = secondaryIsReady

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

/** The load, fade, swap and dispose steps the shipped audio backends share, around the real fader. */
internal class SlotEngine : GaplessEngine() {
	class Slot {
		var track: String = ""
		var gain: Float = 1f
		var rate: Double = 1.0
		var playing: Boolean = false
		var released: Boolean = false
	}

	private val fader = EqualPowerCrossfader()

	/** While set, the second slot starts only once it is completed, as a hop to another thread does. */
	var startGate: CompletableDeferred<Unit>? = null

	/** The length the second slot reports once it is the current one; 0 while it is unknown. */
	var secondaryDuration: Double = 0.0

	var current: Slot = Slot()
		private set

	var standby: Slot? = null
		private set

	private val slots: MutableList<Slot> = mutableListOf(current)

	/** The tracks a listener hears right now. */
	fun audible(): List<String> = slots.filter { it.playing && !it.released && it.gain > 0f }.map { it.track }

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		// A real engine stops for a load, and says so.
		if (current.playing) pause()
		current.track = url.substringAfterLast('/')
		super.load(url, opts)
	}

	// A real engine that already plays reports nothing new.
	override suspend fun play() {
		if (current.playing) return
		current.playing = true
		super.play()
	}

	override fun state(): BackendState = if (current.playing) BackendState.PLAYING else BackendState.PAUSED

	override fun playbackRate(): Double = current.rate

	override fun playbackRate(rate: Double) {
		current.rate = rate
	}

	override fun pause() {
		current.playing = false
		super.pause()
	}

	override fun stop() {
		current.playing = false
		super.stop()
	}

	override suspend fun loadSecondary(url: String) {
		val next: Slot = standby ?: Slot().also { slots += it }
		standby = next
		next.gain = 0f
		next.track = url.substringAfterLast('/')
		super.loadSecondary(url)
	}

	override suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
	) {
		val incoming: Slot = standby ?: return
		val outgoing: Slot = current
		log += "fade:$durationMs"
		val fade = EqualPowerCrossfader.Fade(outgoing.gain, durationMs, curve)
		if (!fader.run(SlotGain(outgoing), SlotGain(incoming), fade)) return
		outgoing.playing = false
		// Position is per slot: the swapped-in track reports how far its own fade got.
		currentTimeValue = durationMs / MILLIS_PER_SECOND
		durationValue = secondaryDuration
		current = incoming
		standby = outgoing
	}

	override fun disposeSecondary() {
		super.disposeSecondary()
		fader.cancel()
		val next: Slot = standby ?: return
		standby = null
		next.playing = false
		next.released = true
	}

	private inner class SlotGain(
		private val slot: Slot,
	) : GainSink {
		override fun gain(): Float = slot.gain

		override fun gain(value: Float) {
			slot.gain = value
		}

		override suspend fun play() {
			startGate?.await()
			slot.playing = true
		}

		override fun releaseAfterFade() = Unit
	}

	private companion object {
		const val MILLIS_PER_SECOND = 1000.0
	}
}

/** A player, its engine and the real [AutoAdvancePlugin], wired the way the app wires them. */
internal class GaplessRig<E : GaplessEngine>(
	val scope: TestScope,
	val player: NMMusicPlayer,
	val engine: E,
) {
	var plugin: AutoAdvancePlugin? = null

	/** Lets everything the last call launched run. */
	fun settle() = scope.testScheduler.runCurrent()

	/** Lets [ms] pass on the clock a real fade runs on. */
	fun pass(ms: Long) {
		scope.testScheduler.advanceTimeBy(ms)
		settle()
	}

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

	/** Lets the second slot start that waited at [gate]. */
	fun open(gate: CompletableDeferred<Unit>?) {
		gate?.complete(Unit)
		settle()
	}

	/** What a host sees of a track change, with who asked for the play. */
	fun recordAdvance(): List<String> {
		val seen: MutableList<String> = mutableListOf()
		player.on(CoreEvents.Ended) { seen += "ended" }
		player.on(CoreEvents.BeforeNext) { seen += "beforeNext:${it.data.source}" }
		player.on(CoreEvents.Next) { seen += "next:${it.source}" }
		player.on(CoreEvents.Item) { seen += "item:${it.item?.id}" }
		player.on(CoreEvents.MediaReady) { seen += "mediaReady" }
		player.on(CoreEvents.BeforePlay) { seen += "beforePlay:${it.data.source}" }
		player.on(CoreEvents.Play) { seen += "play:${it.source}" }
		player.on(CoreEvents.Playing) { seen += "playing" }
		return seen
	}

	/** Plans the file [name] through the second slot and leaves it waiting for its load. */
	fun planSource(name: String) {
		engine.secondaryGate = CompletableDeferred()
		scope.backgroundScope.launch {
			player.crossfadeToSource("https://media.example/$name", CrossfadeOptions(duration = 1.0))
		}
		settle()
	}
}

internal suspend fun TestScope.gaplessRig(
	ids: List<String> = listOf("a", "b", "c"),
	opts: AutoAdvanceOptions? = AutoAdvanceOptions(),
	start: String = ids.first(),
	crossfadeSeconds: Double = 0.0,
	autoStart: Boolean = true,
): GaplessRig<GaplessEngine> = gaplessRig(GaplessEngine(), ids, opts, start, crossfadeSeconds, autoStart)

/** Crossfade off, with the next track prepared in the second slot. */
internal suspend fun TestScope.preparingRig(
	ids: List<String> = listOf("a", "b", "c"),
	opts: AutoAdvanceOptions = AutoAdvanceOptions(prepareNext = true),
	start: String = ids.first(),
): GaplessRig<SlotEngine> = gaplessRig(SlotEngine(), ids, opts, start)

@Suppress("LongParameterList")
internal suspend fun <E : GaplessEngine> TestScope.gaplessRig(
	engine: E,
	ids: List<String> = listOf("a", "b", "c"),
	opts: AutoAdvanceOptions? = AutoAdvanceOptions(),
	start: String = ids.first(),
	crossfadeSeconds: Double = 0.0,
	autoStart: Boolean = true,
): GaplessRig<E> {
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
