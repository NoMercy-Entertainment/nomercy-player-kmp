// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.MediaFormatError
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.StateError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PreventReason
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class SigningAuth : AuthController() {
	override fun transformUrl(url: String): String = "$url?token=abc"
}

class PlayerContextTest {
	@Test
	fun aPhaseChangeReportsBothEndsOfTheMove() {
		val ctx = newContext()
		val log = EventLog()
		log.record(ctx, CoreEvents.Phase) { "${it.from}->${it.to}" }

		ctx.transitionPhase(PlayerPhase.READY)

		assertEquals(PlayerPhase.READY, ctx.phase)
		assertEquals(listOf("IDLE->READY"), log.names)
	}

	@Test
	fun transitioningToThePhaseItIsAlreadyInSaysNothing() {
		val ctx = newContext()
		val log = EventLog()
		log.record(ctx, CoreEvents.Phase) { "fired" }

		ctx.transitionPhase(PlayerPhase.IDLE)

		// A chrome that redraws on every phase event must not redraw for a
		// change that did not happen.
		assertEquals(emptyList(), log.names)
	}

	@Test
	fun aTransportCallBeforeSetupSaysItIsNotReady() {
		val ctx = newContext()

		val failure = assertFailsWith<PlayerError> { ctx.assertReady() }

		assertEquals("core:player/not-ready", failure.code)
	}

	@Test
	fun aTransportCallAfterDisposeSaysSoInsteadOfSayingNotReady() {
		val ctx = newContext()
		ctx.transitionPhase(PlayerPhase.DISPOSED)

		val failure = assertFailsWith<PlayerError> { ctx.assertReady() }

		// Two different bugs in the calling code; one message would hide which.
		assertEquals("core:player/disposed", failure.code)
	}

	@Test
	fun disposingIsRefusedFromTheMomentItStartsNotWhenItFinishes() {
		val ctx = newContext()
		ctx.transitionPhase(PlayerPhase.DISPOSING)

		assertEquals(
			"core:player/disposed",
			assertFailsWith<PlayerError> { ctx.assertReady() }.code,
		)
	}

	@Test
	fun aReadyPlayerPassesTheGuard() {
		val ctx = newContext()
		ctx.transitionPhase(PlayerPhase.PLAYING)

		ctx.assertReady()
	}

	@Test
	fun loadingHandsTheEngineAnAuthorisedUrl() =
		runTest {
			val ctx = newContext()
			ctx.auth = SigningAuth()

			ctx.load(TestItem("a"))

			// Every transport route ends up here, so a per-library loader cannot
			// forget about authorisation.
			assertEquals(listOf("https://example.test/a?token=abc"), ctx.fakeBackend().loadedUrls)
		}

	@Test
	fun loadingAnnouncesItselfBeforeTheEngineSeesAnything() =
		runTest {
			val ctx = newContext()
			val seen: MutableList<String> = mutableListOf()
			ctx.on(CoreEvents.BeforeLoad) { seen += it.data.item.id }

			ctx.load(TestItem("a"))

			// The reference dispatches this first and a consumer reads the item off
			// it. LiveTranscodingPlugin subscribes here and heard nothing ever,
			// because the event was declared, catalogued, given a payload — and
			// dispatched by no code path in the library.
			assertEquals(listOf("a"), seen)
		}

	@Test
	fun aPreventedLoadNeverReachesTheEngineAndSaysWhy() =
		runTest {
			val ctx = newContext()
			ctx.on(CoreEvents.BeforeLoad) { it.preventDefault() }
			val refusals: MutableList<String> = mutableListOf()
			ctx.on(CoreEvents.LoadPrevented) { refusals += it.reason }

			ctx.load(TestItem("a"))

			assertTrue(ctx.fakeBackend().loadedUrls.isEmpty())
			assertEquals(listOf(PreventReason.ListenerPrevented), refusals)
		}

	@Test
	fun loadingWithoutAnAuthControllerUsesTheUrlAsGiven() =
		runTest {
			val ctx = newContext()

			ctx.load(TestItem("a"))

			assertEquals(listOf("https://example.test/a"), ctx.fakeBackend().loadedUrls)
		}

	@Test
	fun loadingPassesItsOptionsThroughAndClearsTheEndingSoonLatch() =
		runTest {
			val ctx = newContext()
			ctx.itemEndingSoonEmitted = true

			ctx.load(TestItem("a"), LoadOptions(startPositionMs = 5_000, autoplay = true))

			val opts = ctx.fakeBackend().loadedOptions.single()
			assertEquals(5_000, opts.startPositionMs)
			assertTrue(opts.autoplay)
			// Cleared so itemEndingSoon fires once per item rather than never again.
			assertFalse(ctx.itemEndingSoonEmitted)
		}

	@Test
	fun aBeforeLoadListenerSeesTheSavedPositionOnTheFirstLoad() =
		runTest {
			val ctx = newContext()
			ctx.startPositionFor = { 90_000L }
			val starts = mutableListOf<Double?>()
			ctx.on(CoreEvents.BeforeLoad) { starts += it.data.startAt }

			ctx.load(TestItem("a"))

			assertEquals(listOf<Double?>(90.0), starts)
			assertEquals(
				90_000L,
				ctx
					.fakeBackend()
					.loadedOptions
					.single()
					.startPositionMs,
			)
		}

	@Test
	fun aReplacementItemResumesItsOwnProgress() =
		runTest {
			val ctx = newContext()
			ctx.startPositionFor = { if (it.id == "a") 90_000L else 12_000L }
			ctx.on(CoreEvents.BeforeLoad) { it.data = it.data.copy(item = TestItem("b")) }

			ctx.load(TestItem("a"))

			assertEquals(
				12_000L,
				ctx
					.fakeBackend()
					.loadedOptions
					.single()
					.startPositionMs,
			)
		}

	@Test
	fun aLoadWithoutStartFreshStillResumesSavedProgress() =
		runTest {
			val ctx = newContext()
			ctx.startPositionFor = { 90_000L }

			ctx.load(TestItem("a"))
			ctx.load(TestItem("a"), LoadOptions(startFresh = true))

			val seen = ctx.fakeBackend().loadedOptions
			assertEquals(90_000L, seen[0].startPositionMs)
			assertEquals(0L, seen[1].startPositionMs)
		}

	@Test
	fun anInvalidStartCannotReplaceTheRequestedPosition() =
		runTest {
			val ctx = newContext()
			ctx.on(CoreEvents.BeforeLoad) { it.data = it.data.copy(startAt = Double.NaN) }
			ctx.load(TestItem("a"), LoadOptions(startPositionMs = 12_000L))
			ctx.load(TestItem("b"), LoadOptions(startPositionMs = Long.MAX_VALUE))

			assertEquals(listOf(12_000L, 0L), ctx.fakeBackend().loadedOptions.map { it.startPositionMs })
		}

	@Test
	fun aBeforeLoadListenerDecidesWhereAStartFreshLoadStarts() =
		runTest {
			val ctx = newContext()
			ctx.startPositionFor = { 90_000L }
			ctx.on(CoreEvents.BeforeLoad) { it.data = it.data.copy(startAt = 103.0) }

			ctx.load(TestItem("a"), LoadOptions(startFresh = true))

			assertEquals(
				103_000L,
				ctx
					.fakeBackend()
					.loadedOptions
					.single()
					.startPositionMs,
			)
		}

	@Test
	fun aStartFreshLoadWhoseListenerSetsNoStartStillStartsAtZero() =
		runTest {
			val ctx = newContext()
			ctx.startPositionFor = { 90_000L }
			val offered: MutableList<Double?> = mutableListOf()
			ctx.on(CoreEvents.BeforeLoad) { offered += it.data.startAt }

			ctx.load(TestItem("a"), LoadOptions(startFresh = true))

			assertEquals(listOf<Double?>(null), offered)
			assertEquals(
				0L,
				ctx
					.fakeBackend()
					.loadedOptions
					.single()
					.startPositionMs,
			)
		}

	@Test
	fun aContextWithNoBackendSaysSoRatherThanLoadingNothing() =
		runTest {
			// This used to be a no-op on the reasoning that setup wires the backend
			// and a load before that is harmless. It is not harmless: the load
			// recorded the item and announced mediaReady, so a caller was told the
			// media was ready by a player that had nowhere to play it. The web
			// raises core:player/backend-missing here and so does this.
			val ctx = PlayerContext()

			val raised = assertFailsWith<StateError> { ctx.load(TestItem("a")) }

			assertEquals(CoreErrorCodes.BACKEND_MISSING, raised.code)
		}

	@Test
	fun anItemWithNoUrlIsRefusedBeforeTheEngineSeesIt() =
		runTest {
			val ctx = PlayerContext()

			val raised = assertFailsWith<MediaFormatError> { ctx.load(TestItem("a").copy(url = "")) }

			assertEquals(CoreErrorCodes.MISSING_URL, raised.code)
		}
}
