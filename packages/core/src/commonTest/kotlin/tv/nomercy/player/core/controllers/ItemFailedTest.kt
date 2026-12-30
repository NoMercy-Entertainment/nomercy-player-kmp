// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.stateError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.emptyPlaylistFailure
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun outage(): EngineFailure =
	EngineFailure(STALLED_CODE, 0, ReasonCode.NETWORK_UNREACHABLE).apply { isFinal = true }

@OptIn(ExperimentalCoroutinesApi::class)
class RestoredLineTest {
	private val backend = FakeMediaBackend()
	private val system = FakeSystemTransport()
	private val said = mutableListOf<String>()

	private suspend fun TestScope.playing(vararg ids: String): ComposedPlayer {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		player.queue(items(*ids))
		player.setup()
		player.addPlugin(MediaSessionPlugin(PlayerTransportCommands(player, this)) { system })
		player.play()
		backend.fire(CanonicalBackendEvent.CAN_PLAY)
		player.on(CoreEvents.Pause) { said += "pause" }
		player.on(CoreEvents.Play) { said += "play" }
		player.on(CoreEvents.ItemFailed) { said += "itemFailed ${it.item.id}" }
		return player
	}

	@Test
	fun anOnlineReadingWithoutALossCannotRetryTheTitle() =
		runTest {
			val player = playing("a")
			backend.fire(CanonicalBackendEvent.ERROR, outage())
			runCurrent()
			player.context.emit(CoreEvents.NetworkOnline, Unit)
			runCurrent()
			assertEquals(1, backend.loadedUrls.size)
			player.context.emit(CoreEvents.NetworkOffline, Unit)
			player.context.emit(CoreEvents.NetworkOnline, Unit)
			runCurrent()
			assertEquals(2, backend.loadedUrls.size)
		}

	@Test
	fun returningOnlineCannotRestartACertainFailure() =
		runTest {
			val player = playing("a")
			backend.fire(CanonicalBackendEvent.ERROR, EngineFailure("media/decode-fatal-all", 0).apply { isFinal = true })
			runCurrent()
			player.bridge.onNetworkRestored()
			runCurrent()
			assertEquals(1, backend.loadedUrls.size)
			assertEquals(PlayState.PAUSED, player.playState())
		}

	@Test
	fun aRestoredLineReopensTheFailedTitleAtItsLastPosition() =
		runTest {
			val player = playing("a")
			backend.currentTimeValue = 42.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			backend.fire(CanonicalBackendEvent.ERROR, outage())
			runCurrent()
			backend.currentTimeValue = 0.0
			assertEquals(TransportPlaybackState.STOPPED, system.lastState)
			player.bridge.onNetworkRestored()
			runCurrent()
			assertEquals(listOf("pause", "itemFailed a", "play"), said)
			val restart = backend.loadedOptions.last()
			assertEquals(42_000L, restart.startPositionMs)
			assertEquals(PlayState.PLAYING, player.playState())
			assertEquals(TransportPlaybackState.PLAYING, system.lastState)
			assertEquals(null, system.playbackError)
			assertEquals(PlayerPhase.PLAYING, player.phase())
		}

	@Test
	fun playAfterAFailureHalfwayGoesOnWhereTheTitleStopped() =
		runTest {
			val player = playing("a")
			backend.currentTimeValue = 42.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)
			backend.fire(CanonicalBackendEvent.ERROR, outage())
			runCurrent()
			backend.currentTimeValue = 0.0
			player.play()
			val restart = backend.loadedOptions.last()
			assertEquals(42_000L, restart.startPositionMs)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	@Test
	fun anEngineThatPlaysOnByItselfSaysPlayAgain() =
		runTest {
			playing("a")
			backend.fire(CanonicalBackendEvent.ERROR, outage())
			runCurrent()
			assertEquals(0, backend.stopCount)
			backend.fire(CanonicalBackendEvent.PLAYING)
			backend.fire(CanonicalBackendEvent.PLAYING)
			assertEquals(listOf("pause", "itemFailed a", "play"), said)
		}

	@Test
	fun aRestoredLineLeavesTheNextTitleAlone() =
		runTest {
			val player = playing("a", "b")
			backend.fire(CanonicalBackendEvent.ERROR, outage())
			runCurrent()
			player.bridge.onNetworkRestored()
			player.next()
			val loads = backend.loadedUrls.toList()
			runCurrent()
			assertEquals(loads, backend.loadedUrls)
			player.bridge.onNetworkRestored()
			runCurrent()
			assertEquals(loads, backend.loadedUrls)
		}

	@Test
	fun pausingAfterTheFailureWithdrawsRecovery() =
		runTest {
			val player = playing("a")
			backend.fire(CanonicalBackendEvent.ERROR, outage())
			runCurrent()
			player.pause()
			player.bridge.onNetworkRestored()
			backend.fire(CanonicalBackendEvent.PLAYING)
			runCurrent()
			assertEquals(PlayState.PAUSED, player.playState())
			assertEquals(1, backend.loadedUrls.size)
		}
}

// itemFailed fires once for every item that fails to start, as on the web trio:
// a backend rejection, a missing url, a throw while resolving the url, and the
// failures next() answers. A refreshed 401 and a replaced load stay silent.
@OptIn(ExperimentalCoroutinesApi::class)
class ItemFailedTest {
	private companion object {
		const val PUMPS: Int = 20
	}

	private class ScriptedBackend : FakeMediaBackend() {
		val script: MutableMap<String, ArrayDeque<EngineFailure?>> = mutableMapOf()
		var rejection: Throwable? = null
		var isNeverReady: Boolean = false

		// Holds the load of item "a" until released, then rejects it.
		var holdA: CompletableDeferred<Unit>? = null
		var repeatFailure = false

		override suspend fun load(
			url: String,
			opts: LoadOptions,
		) {
			if (url.endsWith("/a") && holdA != null) {
				holdA?.await()
				error("late failure")
			}
			rejection?.let { throw it }
			if (isNeverReady) {
				loadedUrls += url
				return
			}
			val failure: EngineFailure? = script[url]?.removeFirstOrNull()
			if (failure == null) {
				super.load(url, opts)
				return
			}
			loadedUrls += url
			fire(CanonicalBackendEvent.ERROR, failure)
			if (repeatFailure) fire(CanonicalBackendEvent.ERROR, failure)
		}
	}

	private class Rig(
		scope: TestScope,
		val backend: ScriptedBackend,
	) {
		val player: ComposedPlayer = ComposedPlayer(backend, scope = scope.backgroundScope)
		val failed: MutableList<ItemFailed> = mutableListOf()
		val skipped: MutableList<String> = mutableListOf()
		val fatals: MutableList<String> = mutableListOf()
		val said: MutableList<String> = mutableListOf()

		init {
			player.on(CoreEvents.ItemFailed) { failed += it }
			player.on(CoreEvents.ItemSkipped) { skipped += it.item.id }
			player.on(CoreEvents.Fatal) { fatals += it.code }
		}
	}

	private suspend fun TestScope.rig(
		vararg ids: String,
		auth: AuthController? = null,
	): Rig {
		val rig = Rig(this, ScriptedBackend())
		auth?.let { rig.player.auth(it) }
		rig.player.queue(ids.map { TestItem(it) })
		rig.player.setup()
		return rig
	}

	private fun TestScope.pump() {
		repeat(PUMPS) {
			runCurrent()
			advanceTimeBy(1)
		}
	}

	private fun url(id: String): String = "https://example.test/$id"

	private fun ScriptedBackend.fail(
		id: String,
		vararg failures: EngineFailure,
	) {
		script[url(id)] = ArrayDeque(failures.toList())
	}

	private class RefreshingAuth : AuthController() {
		override suspend fun refresh(): Boolean = true
	}

	@Test
	fun aDirectStreamOwnsItsEngineFailure() =
		runTest {
			val rig = playing("a")
			rig.player.load(TestItem("stream"))
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()

			assertEquals(listOf("stream"), rig.failed.map { it.item.id })
			assertEquals(1, rig.backend.stopCount)
		}

	@Test
	fun toggleAfterAThrownOpenRetriesThatStream() =
		runTest {
			val rig = playing("a")
			val stream = TestItem("stream")
			rig.backend.rejection = IllegalStateException("missing")
			assertFailsWith<PlayerError> { rig.player.load(stream) }
			rig.backend.rejection = null
			rig.player.togglePlayback()

			assertEquals(stream.url, rig.backend.loadedUrls.last())
			assertEquals(PlayState.PLAYING, rig.player.context.playState)
			assertEquals(listOf(stream.id), rig.failed.map { it.item.id })
		}

	@Test
	fun aBackendRejectionCarriesItsPlayerError() =
		runTest {
			val rig: Rig = rig("a")
			val error = PlayerError(code = "stream:hls/fatal", scope = ErrorScope.core())
			rig.backend.rejection = error

			assertFailsWith<PlayerError> { rig.player.load(TestItem("a")) }

			assertEquals(listOf("a"), rig.failed.map { it.item.id })
			assertSame(error, rig.failed.single().error)
		}

	@Test
	fun aCauseThatIsNoPlayerErrorIsWrappedAsLoadFailed() =
		runTest {
			val rig: Rig = rig("a")
			val cause = IllegalStateException("Format error")
			rig.backend.rejection = cause

			assertFailsWith<PlayerError> { rig.player.load(TestItem("a")) }

			val error: PlayerError = rig.failed.single().error
			assertEquals(CoreErrorCodes.LOAD_FAILED, error.code)
			assertSame(cause, error.cause)
			assertTrue(error.message?.contains("Format error") == true, "the cause's words reach the message")
			assertEquals("a", error.context["id"])
		}

	@Test
	fun theThrownLoadFailureKeepsWhatTheEngineThrew() =
		runTest {
			val rig: Rig = rig("a")
			val cause = IllegalStateException("Format error")
			rig.backend.rejection = cause

			val thrown: PlayerError = assertFailsWith<PlayerError> { rig.player.load(TestItem("a")) }

			assertSame(cause, thrown.cause)
		}

	@Test
	fun aPlayerErrorFromTheEngineIsThrownAsItIs() =
		runTest {
			val rig: Rig = rig("a")
			val error: PlayerError = stateError(CoreErrorCodes.PLATFORM_CONTEXT_MISSING, "no context")
			rig.backend.rejection = error

			val thrown: PlayerError = assertFailsWith<PlayerError> { rig.player.load(TestItem("a")) }

			assertSame(error, thrown)
			assertSame(error, rig.failed.single().error)
		}

	@Test
	fun anItemWithoutAUrlFails() =
		runTest {
			val rig: Rig = rig("a")

			assertFailsWith<PlayerError> { rig.player.load(TestItem("no-url", url = "")) }

			assertEquals(listOf("no-url"), rig.failed.map { it.item.id })
			assertEquals(
				CoreErrorCodes.MISSING_URL,
				rig.failed
					.single()
					.error.code,
			)
		}

	@Test
	fun aThrowWhileResolvingTheUrlFails() =
		runTest {
			val auth =
				object : AuthController() {
					override fun transformUrl(url: String): String = error("signing key gone")
				}
			val rig: Rig = rig("a", auth = auth)

			assertFailsWith<IllegalStateException> { rig.player.load(TestItem("a")) }

			assertEquals(listOf("a"), rig.failed.map { it.item.id })
			assertEquals(
				CoreErrorCodes.LOAD_FAILED,
				rig.failed
					.single()
					.error.code,
			)
			assertTrue(
				rig.failed
					.single()
					.error.message
					?.contains("signing key gone") == true,
			)
		}

	@Test
	fun aTitleThatGivesUpWhilePlayingSaysPauseOnceThenItemFailed() =
		runTest {
			val rig: Rig = playing("a", "b")

			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()

			assertEquals(listOf("pause", "itemFailed a"), rig.said)
			assertEquals(PlayState.PAUSED, rig.player.context.playState)
		}

	@Test
	fun nextStillPlaysTheFollowingTitleAfterAGiveUp() =
		runTest {
			val rig: Rig = playing("a", "b")
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()

			rig.player.next()
			pump()

			val current = rig.player.context.queue
			assertEquals("b", current.current()?.id)
			assertEquals(PlayState.PLAYING, rig.player.context.playState)
		}

	@Test
	fun anEmptyPlaylistReportedDuringErrorDeliveryFailsOnlyOnce() =
		runTest {
			val rig = playing("a")
			val failure = emptyPlaylistFailure()
			val errors = mutableListOf<String>()
			rig.player.on(CoreEvents.Error) {
				errors += it.code
				if (errors.size == 1) rig.backend.fire(CanonicalBackendEvent.ERROR, failure)
			}
			rig.backend.fire(CanonicalBackendEvent.ERROR, failure)
			assertEquals(listOf(failure.code), errors)
			assertEquals(1, rig.failed.size)
		}

	@Test
	fun aThrownLoadAndALateEngineFailureGiveOneErrorAndOneFailedItem() =
		runTest {
			val rig = rig("a")
			val errors = mutableListOf<String>()
			rig.player.on(CoreEvents.Error) { errors += it.code }
			rig.backend.rejection = PlayerError(CoreErrorCodes.MEDIA_ABSENT, scope = ErrorScope.core())
			assertFailsWith<PlayerError> { rig.player.load(TestItem("a")) }
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			assertEquals(listOf(CoreErrorCodes.MEDIA_ABSENT), errors)
			assertEquals(1, rig.failed.size)
		}

	@Test
	fun aFinalFailureNeedsANewPlayBeforeTheEngineCanPlayAgain() =
		runTest {
			val rig: Rig = playing("a")
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()
			rig.said.clear()

			rig.backend.fire(CanonicalBackendEvent.PLAYING, Unit)
			assertEquals(emptyList(), rig.said)
			rig.player.play()
			rig.backend.fire(CanonicalBackendEvent.PLAYING, Unit)
			rig.backend.fire(CanonicalBackendEvent.PLAYING, Unit)

			assertEquals(listOf("play"), rig.said)
		}

	@Test
	fun aNextTitleThatFailsWhileLoadingSaysNoPauseAndTheQueueGoesOn() =
		runTest {
			val rig: Rig = playing("a", "b", "c")
			rig.backend.fail("b", EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 404))

			rig.player.next()
			pump()

			assertEquals(listOf("itemFailed b"), rig.said.filter { it != "play" })
			val current = rig.player.context.queue
			assertEquals("c", current.current()?.id)
			assertEquals(PlayState.PLAYING, rig.player.context.playState)
		}

	@Test
	fun aDirectFailedLoadCannotPlayAnEmptyEngine() =
		runTest {
			val rig = rig()
			rig.backend.rejection = IllegalStateException("File unavailable")
			rig.backend.fire(CanonicalBackendEvent.LOAD_START)
			assertFailsWith<PlayerError> { rig.player.load(TestItem("a")) }
			assertEquals(BufferState.IDLE, rig.player.bufferState())

			rig.backend.rejection = null
			rig.player.play()
			assertEquals(listOf(url("a")), rig.backend.loadedUrls)
			assertEquals(1, rig.backend.playCount)
		}

	@Test
	fun aFailedOpenClearsLoadingAndPlayTriesTheItemAgain() =
		runTest {
			val rig = rig("a")
			rig.backend.isNeverReady = true
			rig.player.load(TestItem("a"))
			rig.backend.fire(CanonicalBackendEvent.LOAD_START)
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()
			assertEquals(BufferState.IDLE, rig.player.bufferState())

			rig.backend.isNeverReady = false
			rig.player.play()
			assertEquals(listOf(url("a"), url("a")), rig.backend.loadedUrls)
		}

	@Test
	fun aTitleThatFailsBeforeAnythingPlayedFailsAndNoLongerSaysItPlays() =
		runTest {
			val rig: Rig = rig("a")
			rig.backend.isNeverReady = true
			rig.player.load(TestItem("a"))
			// Play was asked and the engine is not ready: the fake's own play() would say it already plays.
			rig.player.context.playState = PlayState.PLAYING
			rig.player.on(CoreEvents.Pause) { rig.said += "pause" }
			rig.player.on(CoreEvents.ItemFailed) { rig.said += "itemFailed ${it.item.id}" }

			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()

			assertEquals(listOf("itemFailed a"), rig.said)
			assertEquals(PlayState.PAUSED, rig.player.context.playState)
		}

	@Test
	fun aTitleThatFailsOnceReadySaysItDoesNotPlay() =
		runTest {
			val rig: Rig = rig("a")
			rig.player.load(TestItem("a"))
			rig.player.play()
			rig.backend.fire(CanonicalBackendEvent.CAN_PLAY, Unit)
			rig.player.on(CoreEvents.ItemFailed) { rig.said += "itemFailed ${it.item.id}" }

			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			pump()

			assertEquals(listOf("itemFailed a"), rig.said)
			assertEquals(PlayState.PAUSED, rig.player.context.playState)
		}

	private fun finalFailure(): EngineFailure = EngineFailure("media/decode-fatal-all", 0).apply { isFinal = true }

	private suspend fun TestScope.playing(vararg ids: String): Rig {
		val rig: Rig = rig(*ids)
		rig.player.load(TestItem(ids.first()))
		rig.player.play()
		rig.backend.fire(CanonicalBackendEvent.CAN_PLAY, Unit)
		rig.backend.fire(CanonicalBackendEvent.PLAYING, Unit)
		pump()
		rig.player.on(CoreEvents.Pause) { rig.said += "pause" }
		rig.player.on(CoreEvents.Play) { rig.said += "play" }
		rig.player.on(CoreEvents.ItemFailed) { rig.said += "itemFailed ${it.item.id}" }
		return rig
	}

	@Test
	fun aLoadThatSucceedsIsSilent() =
		runTest {
			val rig: Rig = rig("a")

			rig.player.load(TestItem("a"))

			assertEquals(emptyList(), rig.failed)
		}

	@Test
	fun aFailedLoadThatANewerLoadReplacedIsSilent() =
		runTest {
			val rig: Rig = rig("a", "b")
			val hold = CompletableDeferred<Unit>()
			rig.backend.holdA = hold

			val first = launch { runCatching { rig.player.load(TestItem("a")) } }
			runCurrent()
			val second = launch { rig.player.load(TestItem("b")) }
			runCurrent()
			rig.backend.fire(CanonicalBackendEvent.ERROR, finalFailure())
			hold.complete(Unit)
			pump()
			first.join()
			second.join()

			assertEquals(emptyList(), rig.failed)
			assertEquals("b", rig.player.context.loadedItemId)
			assertEquals(0, rig.backend.stopCount)
		}

	@Test
	fun aMissingItemFiresOnceBesideItemSkipped() =
		runTest {
			val rig: Rig = rig("a", "b", "c")
			rig.player.load(TestItem("a"))
			rig.backend.repeatFailure = true
			rig.backend.fail("b", EngineFailure(CoreErrorCodes.MEDIA_ABSENT, 404))

			rig.player.next()
			pump()

			assertEquals(listOf("b"), rig.skipped)
			assertEquals(listOf("b"), rig.failed.map { it.item.id })
			assertEquals(
				404,
				rig.failed
					.single()
					.error.context["httpStatus"],
			)
		}

	@Test
	fun aServerErrorFiresOnceBesideFatal() =
		runTest {
			val rig: Rig = rig("a", "b", "c")
			rig.player.load(TestItem("a"))
			rig.backend.fail("b", EngineFailure(CoreErrorCodes.SERVER_ERROR, 500))

			rig.player.next()
			pump()

			assertEquals(listOf(CoreErrorCodes.SERVER_ERROR), rig.fatals)
			assertEquals(listOf("b"), rig.failed.map { it.item.id })
			assertEquals(
				500,
				rig.failed
					.single()
					.error.context["httpStatus"],
			)
		}

	@Test
	fun aLateSignInFailureFromNextLeavesTheNewStreamPlaying() =
		runTest {
			val rig = playing("a", "b")
			val renewal = CompletableDeferred<Boolean>()
			rig.player.context.authRefresher = { renewal.await() }
			rig.backend.fail("b", EngineFailure(CoreErrorCodes.UNAUTHENTICATED, 401))
			rig.player.next()
			pump()
			val stream = TestItem("stream")
			rig.player.load(stream)
			rig.player.play()
			renewal.complete(false)
			pump()

			assertEquals(emptyList(), rig.failed)
			assertEquals(stream.id, rig.player.context.loadedItemId)
			assertEquals(PlayState.PLAYING, rig.player.context.playState)
		}

	@Test
	fun aRefreshThatRepairsA401IsSilent() =
		runTest {
			val rig: Rig = rig("a", "b", "c", auth = RefreshingAuth())
			rig.player.load(TestItem("a"))
			rig.backend.fail("b", EngineFailure(CoreErrorCodes.UNAUTHENTICATED, 401))

			rig.player.next()
			pump()

			assertEquals(2, rig.backend.loadedUrls.count { it == url("b") })
			assertEquals(emptyList(), rig.failed)
		}

	@Test
	fun aStill401AfterTheRefreshFiresOnce() =
		runTest {
			val rig: Rig = rig("a", "b", "c", auth = RefreshingAuth())
			rig.player.load(TestItem("a"))
			val unauthorized = EngineFailure(CoreErrorCodes.UNAUTHENTICATED, 401)
			rig.backend.fail("b", unauthorized, unauthorized)

			rig.player.next()
			pump()

			assertEquals(listOf("b"), rig.failed.map { it.item.id })
			assertEquals(
				401,
				rig.failed
					.single()
					.error.context["httpStatus"],
			)
		}
}
