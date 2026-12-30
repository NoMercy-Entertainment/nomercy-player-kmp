// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals

// An engine whose load ends when the test says so, and how.
private class OpeningBackend : FakeMediaBackend() {
	val opened = CompletableDeferred<Unit>()
	var asked: Int = 0

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		asked++
		fire(CanonicalBackendEvent.LOAD_START)
		opened.await()
		super.load(url, opts)
	}
}

class PlayPendingTest {
	private val backend = OpeningBackend()
	private val player = ComposedPlayer(backend)
	private val heard = mutableListOf<String>()
	private val system = FakeSystemTransport()

	private suspend fun TestScope.opening(
		autoplay: Boolean = true,
		alreadyPlaying: Boolean = false,
	): Job {
		player.setup()
		player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { system })
		player.queue(items("a", "b"))
		if (alreadyPlaying) backend.fire(CanonicalBackendEvent.PLAY)
		player.on(CoreEvents.PlayPending) { heard += it.toString() }
		player.on(CoreEvents.Play) { heard += "play" }
		player.on(CoreEvents.Playing) { heard += "playing" }
		return launch(start = CoroutineStart.UNDISPATCHED) { player.item("a", autoplay) }
	}

	private suspend fun finish(job: Job) {
		backend.opened.complete(Unit)
		job.join()
	}

	@Test
	fun thePreviousTitlesPauseLeavesTheNewPauseActionOnTheLockScreen() =
		runTest {
			val job = opening(alreadyPlaying = true)
			val action = system.lastState
			finish(job)
			assertEquals(TransportPlaybackState.PLAYING, action)
			assertEquals(listOf("true", "false", "play", "playing"), heard)
		}

	@Test
	fun replacingOneAutoplayWithAnotherKeepsPendingUntilTheLastLoadFinishes() =
		runTest {
			val job = opening()
			val replacement = launch(start = CoroutineStart.UNDISPATCHED) { player.item("b", true) }
			finish(job)
			replacement.join()
			assertEquals(listOf("true", "false", "play", "playing"), heard)
		}

	@Test
	fun anEngineThatOpensInTheBackgroundStillOffersPause() =
		runTest {
			val engine =
				object : FakeMediaBackend() {
					override suspend fun load(
						url: String,
						opts: LoadOptions,
					) {
						fire(CanonicalBackendEvent.LOAD_START)
					}
				}
			val direct = ComposedPlayer(engine)
			direct.setup()
			direct.on(CoreEvents.PlayPending) { heard += it.toString() }
			direct.load(items("a").single(), LoadOptions(autoplay = true))
			assertEquals(listOf("true"), heard)
			direct.togglePlayback()
			assertEquals(listOf("true", "false"), heard)
			assertEquals(PlayState.PAUSED, direct.playState())
		}

	@Test
	fun pausingTheFirstPlayStillReportsReadyOnce() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.setup()
			player.queue(items("a"))
			var ready = 0
			player.on(CoreEvents.MediaReady) { ready++ }
			val opening = launch(start = CoroutineStart.UNDISPATCHED) { player.play() }
			player.togglePlayback()
			finish(opening)
			backend.fire(CanonicalBackendEvent.CAN_PLAY)
			assertEquals(1, ready)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun pendingEndsBeforePlayAndPlaying() =
		runTest {
			val job = opening()
			val snapshot = player.stateFlow.value
			finish(job)
			assertEquals(listOf("true", "false", "play", "playing"), heard)
			assertEquals(PlayState.LOADING, snapshot.playState)
			assertEquals(true, snapshot.offersPause)
		}

	@Test
	fun aTitleThatOpensToWaitOffersPlayTheWholeTime() =
		runTest {
			val job = opening(autoplay = false)
			val snapshot = player.stateFlow.value
			finish(job)
			assertEquals(PlayState.LOADING, snapshot.playState)
			assertEquals(listOf(false, false), listOf(snapshot.offersPause, player.stateFlow.value.offersPause))
		}

	@Test
	fun pauseClearsPendingOnceAndAllowsTheTitleToFinishOpening() =
		runTest {
			val job = opening()
			player.togglePlayback()
			assertEquals(listOf("true", "false"), heard)
			finish(job)
			assertEquals(listOf("true", "false"), heard)
			assertEquals(PlayState.PAUSED, player.playState())
		}

	@Test
	fun stopClearsPending() =
		runTest {
			val job = opening()
			player.stop()
			finish(job)
			assertEquals(listOf("true", "false"), heard)
		}

	@Test
	fun disposalNeverSendsAnotherPendingEvent() =
		runTest {
			val job = opening()
			player.dispose()
			finish(job)
			assertEquals(listOf("true"), heard)
		}

	@Test
	fun aSilentReplacementWithdrawsPlayImmediately() =
		runTest {
			val job = opening()
			val second = launch(start = CoroutineStart.UNDISPATCHED) { player.item("b", false) }
			val beforeReady = heard.toList()
			finish(job)
			second.join()
			assertEquals(listOf("true", "false"), beforeReady)
			assertEquals(beforeReady, heard)
		}

	@Test
	fun playDuringASilentOpenOffersPauseOnTheLockScreen() =
		runTest {
			val job = opening(autoplay = false)
			assertEquals(emptyList(), heard)
			val play = launch(start = CoroutineStart.UNDISPATCHED) { player.play() }
			val action = system.lastState
			player.pause()
			finish(job)
			play.join()
			assertEquals(TransportPlaybackState.PLAYING, action)
			assertEquals(listOf("true", "false"), heard)
		}

	@Test
	fun aRefusedOpenClearsPending() =
		runTest {
			player.on(CoreEvents.BeforeLoad) { it.preventDefault() }
			finish(opening())
			assertEquals(listOf("true", "false"), heard)
		}

	@Test
	fun aFailedOpenClearsPendingWithoutPlaying() =
		runTest {
			val job = opening()
			val failure = EngineFailure("media/decode-fatal-all", 0).apply { isFinal = true }
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			val events = heard.toList()
			finish(job)
			assertEquals(listOf("true", "false"), events)
			assertEquals(TransportPlaybackState.STOPPED, system.lastState)
		}
}

class PlayDuringLoadTest {
	private val backend = OpeningBackend()
	private val ctx = PlayerContext(backend = backend)
	private val queue = QueueController(ctx)
	private val transport = TransportController(ctx, queue)
	private val heard = mutableListOf<String>()

	init {
		queue.transport = transport
		queue.wireQueue()
		ctx.transitionPhase(PlayerPhase.READY)
		ctx.on(CoreEvents.Play) { heard += "play" }
		ctx.on(CoreEvents.ItemFailed) { heard += "itemFailed" }
		ctx.on(CoreEvents.PlayPrevented) { heard += "playPrevented ${it.reason}" }
	}

	private fun TestScope.loadThenPlay(): Pair<Job, Job> {
		val item = items("a").single()
		queue.queue(listOf(item))
		val load = launch(start = CoroutineStart.UNDISPATCHED) { runCatching { ctx.load(item) } }
		val play = launch(start = CoroutineStart.UNDISPATCHED) { transport.play() }
		return load to play
	}

	@Test
	fun toggleWithdrawsPlayWaitingForALoad() =
		runTest {
			val (load, play) = loadThenPlay()
			val toggle = launch(start = CoroutineStart.UNDISPATCHED) { transport.togglePlayback() }
			backend.opened.complete(Unit)
			load.join()
			play.join()
			toggle.join()

			assertEquals(0, backend.playCount)
			assertEquals(PlayState.PAUSED, ctx.playState)
			transport.togglePlayback()
			assertEquals(1, backend.playCount)
		}

	private suspend fun TestScope.toggleWhileOpening(
		autoplay: Boolean,
		toggles: Int,
	) {
		queue.queue(items("a"))
		val opening = launch(start = CoroutineStart.UNDISPATCHED) { queue.item("a", autoplay) }
		val presses = List(toggles) { launch(start = CoroutineStart.UNDISPATCHED) { transport.togglePlayback() } }
		backend.opened.complete(Unit)
		opening.join()
		presses.forEach { it.join() }
		assertEquals(1, backend.asked)
	}

	@Test
	fun togglePausesADirectAutoplayLoad() =
		runTest {
			val opening =
				launch(start = CoroutineStart.UNDISPATCHED) {
					ctx.load(items("a").single(), LoadOptions(autoplay = true))
				}
			val press = launch(start = CoroutineStart.UNDISPATCHED) { transport.togglePlayback() }
			backend.opened.complete(Unit)
			opening.join()
			press.join()

			assertEquals(PlayState.PAUSED, ctx.playState)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun toggleCancelsQueueAutoplay() =
		runTest {
			toggleWhileOpening(autoplay = true, toggles = 1)
			assertEquals(0, backend.playCount)
			assertEquals(PlayState.PAUSED, ctx.playState)
		}

	@Test
	fun twoTogglesRestoreAutoplayOnce() =
		runTest {
			toggleWhileOpening(autoplay = true, toggles = 2)
			assertEquals(1, backend.pauseCount)
			assertEquals(1, backend.playCount)
		}

	@Test
	fun toggleRequestsPlayWhenAutoplayIsOff() =
		runTest {
			// The preceding title still says playing until the engine announces the new source.
			ctx.playState = PlayState.PLAYING
			toggleWhileOpening(autoplay = false, toggles = 1)
			assertEquals(1, backend.playCount)
		}

	private suspend fun TestScope.withSession(system: FakeSystemTransport): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.setup()
		player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { system })
		player.queue(items("a"))
		return player
	}

	@Test
	fun theSessionOffersPauseWhileOpeningAndHonorsIt() =
		runTest {
			val system = FakeSystemTransport()
			val player = withSession(system)
			val opening = launch(start = CoroutineStart.UNDISPATCHED) { player.play() }
			val requested = system.lastState
			val rate = system.lastPlaybackRate
			system.simulateOsAction("pause")
			testScheduler.runCurrent()
			backend.opened.complete(Unit)
			opening.join()

			assertEquals(TransportPlaybackState.PLAYING, requested)
			assertEquals(0.0, rate)
			assertEquals(TransportPlaybackState.PAUSED, system.lastState)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun toggleCancelsPlayFromTheMediaSession() =
		runTest {
			val system = FakeSystemTransport()
			val player = withSession(system)
			system.simulateOsAction("play")
			testScheduler.runCurrent()
			assertEquals(1, backend.asked)
			val press = launch(start = CoroutineStart.UNDISPATCHED) { player.togglePlayback() }
			backend.opened.complete(Unit)
			press.join()
			testScheduler.runCurrent()

			assertEquals(0, backend.playCount)
			assertEquals(PlayState.PAUSED, player.stateFlow.value.playState)
		}

	@Test
	fun stopDuringTheFirstLoadWithdrawsPlayAndReadiness() =
		runTest {
			queue.queue(items("a"))
			val ready = EventLog().capture(ctx, CoreEvents.MediaReady)
			val opening = launch(start = CoroutineStart.UNDISPATCHED) { transport.play() }
			assertEquals(1, backend.asked)

			transport.stop()
			backend.opened.complete(Unit)
			opening.join()

			assertEquals(PlayState.STOPPED, ctx.playState)
			assertEquals(0, backend.playCount)
			assertEquals(0, ready.size)
			assertEquals(null, ctx.loadedItemId)
		}

	@Test
	fun playWaitsForTheOpenLoadThenPlays() =
		runTest {
			val (load, play) = loadThenPlay()

			assertEquals(emptyList(), heard)
			assertEquals(0, backend.playCount)

			backend.opened.complete(Unit)
			load.join()
			play.join()

			assertEquals(listOf("play"), heard)
			assertEquals(1, backend.playCount)
			assertEquals(1, backend.asked)
		}

	@Test
	fun aPauseDuringTheWaitWins() =
		runTest {
			val (load, play) = loadThenPlay()

			transport.pause()
			backend.opened.complete(Unit)
			load.join()
			play.join()

			assertEquals(emptyList(), heard)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun aStopDuringTheWaitWins() =
		runTest {
			val (load, play) = loadThenPlay()

			transport.stop()
			backend.opened.complete(Unit)
			load.join()
			play.join()

			assertEquals(emptyList(), heard)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun aLoadThatFailsIsNeverSaidToPlay() =
		runTest {
			val (load, play) = loadThenPlay()

			backend.opened.completeExceptionally(IllegalStateException("no"))
			load.join()
			play.join()

			assertEquals(listOf("itemFailed"), heard)
			assertEquals(0, backend.playCount)
		}

	@Test
	fun aLoadThatAListenerDropsIsToldAsNothingLoaded() =
		runTest {
			val gate = CompletableDeferred<Unit>()
			ctx.on(CoreEvents.BeforeLoad) { event ->
				event.delay {
					gate.await()
					event.preventDefault()
				}
			}
			val (load, play) = loadThenPlay()

			gate.complete(Unit)
			load.join()
			play.join()

			assertEquals(listOf("playPrevented nothing-loaded"), heard)
			assertEquals(0, backend.playCount)
		}
}
