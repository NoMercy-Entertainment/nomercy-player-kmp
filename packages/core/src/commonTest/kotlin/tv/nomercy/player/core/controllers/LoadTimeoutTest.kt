// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PreventReason
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

// A listener that holds a start past beforeEventTimeoutMs must not leave the viewer without an error.
class LoadTimeoutTest {
	private companion object {
		const val TIMEOUT_MS: Long = 1_000
		const val HOLD_MS: Long = 5_000
	}

	private class Rig(
		val player: ComposedPlayer,
	) {
		val said: MutableList<String> = mutableListOf()
		val failed: MutableList<ItemFailed> = mutableListOf()
	}

	// Holds the beforeLoad of the items in [heldIds] past the limit; every
	// other item loads on its way through untouched.
	private suspend fun TestScope.rig(
		heldIds: Set<String>,
		vararg ids: String,
	): Rig {
		val rig = Rig(ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope))
		rig.player.queue(ids.map { TestItem(it) })
		rig.player.setup(PlayerConfig(beforeEventTimeoutMs = TIMEOUT_MS))
		rig.player.on(CoreEvents.LoadPrevented) { rig.said += "loadPrevented ${it.reason}" }
		rig.player.on(CoreEvents.ItemFailed) { failure ->
			rig.failed += failure
			rig.said += "itemFailed ${failure.item.id}"
		}
		rig.player.on(CoreEvents.BeforeLoad) { event ->
			if (event.data.item.id in heldIds) event.delay { delay(HOLD_MS) }
		}
		return rig
	}

	private fun timedOut(id: String): List<String> =
		listOf("loadPrevented ${PreventReason.DelayTimeout}", "itemFailed $id")

	@Test
	fun aLoadHeldPastTheTimeoutFailsItsItemOnceAfterLoadPrevented() =
		runTest {
			val rig = rig(setOf("a"))

			rig.player.load(TestItem("a"))

			assertEquals(timedOut("a"), rig.said)
			val error: PlayerError = rig.failed.single().error
			assertEquals(CoreErrorCodes.LOAD_FAILED, error.code)
		}

	@Test
	fun aNextHeldPastTheTimeoutFailsItsItemOnce() =
		runTest {
			val rig = rig(setOf("b"), "a", "b")
			rig.player.play()

			rig.player.next()

			assertEquals(timedOut("b"), rig.said)
		}

	@Test
	fun aPlayOnAnEmptyEngineHeldPastTheTimeoutFailsItsItemOnce() =
		runTest {
			val rig = rig(setOf("a"), "a")

			rig.player.play()

			assertEquals(timedOut("a"), rig.said)
		}

	@Test
	fun aLoadAListenerRefusedSendsNoItemFailed() =
		runTest {
			val said = mutableListOf<String>()
			val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)
			player.setup()
			player.on(CoreEvents.LoadPrevented) { said += "loadPrevented ${it.reason}" }
			player.on(CoreEvents.ItemFailed) { said += "itemFailed ${it.item.id}" }
			player.on(CoreEvents.BeforeLoad) { event -> event.preventDefault() }

			player.load(TestItem("a"))

			assertEquals(listOf("loadPrevented ${PreventReason.ListenerPrevented}"), said)
		}

	@Test
	fun aTimedOutLoadThatANewerLoadReplacedStaysSilent() =
		runTest {
			val rig = rig(setOf("a"), "a", "b")

			val first = launch { runCatching { rig.player.load(TestItem("a")) } }
			runCurrent()
			val second = launch { rig.player.load(TestItem("b")) }
			runCurrent()
			first.join()
			second.join()

			assertEquals(emptyList(), rig.failed)
			assertEquals("b", rig.player.context.loadedItemId)
		}
}
