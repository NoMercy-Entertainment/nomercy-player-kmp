// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.ui.devtools

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.devtools.InspectorEvent
import tv.nomercy.player.core.devtools.PlayerInspector
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.testing.FakePlayer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

@OptIn(ExperimentalTestApi::class)
class PlayerInspectorOverlayTest {
	@Test
	fun aWorkerEventFollowsTheTailWithoutRemeasuringDuringApply() =
		runComposeUiTest {
			val player = FakePlayer()
			val inspector = PlayerInspector(player)
			val listState = LazyListState()
			val send = mutableStateOf(false)
			repeat(INITIAL_ROWS) { player.emit(CoreEvents.Play, PlaySource("user")) }

			setContent {
				val events: List<InspectorEvent> by inspector.events.collectAsState()
				InspectorEventList(events, listState, Modifier.height(VIEWPORT))
				if (send.value) {
					DisposableEffect(Unit) {
						emitPauseOnWorker(player)
						onDispose { inspector.dispose() }
					}
				}
				if (events.size > INITIAL_ROWS) {
					// A synchronous scroll replaces the measured layout before side effects run.
					val before: LazyListLayoutInfo = Snapshot.withoutReadObservation { listState.layoutInfo }
					SideEffect { assertSame(before, listState.layoutInfo) }
				}
			}

			runOnIdle { send.value = true }
			waitForIdle()
			onNodeWithText("pause").assertIsDisplayed()
			runOnIdle {
				assertEquals(
					INITIAL_ROWS,
					listState.layoutInfo.visibleItemsInfo
						.last()
						.index,
				)
			}
		}

	private fun emitPauseOnWorker(player: FakePlayer) {
		CompletableFuture
			.runAsync { player.emit(CoreEvents.Pause, PlaySource("user")) }
			.get(WORKER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
	}

	@Test
	fun whatThePlayerAnnouncedReachesTheScreen() =
		runComposeUiTest {
			val player = FakePlayer()
			val inspector = PlayerInspector(player)

			setContent { PlayerInspectorOverlay(inspector) }

			player.emit(CoreEvents.Play, PlaySource("user"))
			waitForIdle()

			onNodeWithText("play").assertIsDisplayed()
			onNodeWithText("PlaySource(source=user)").assertIsDisplayed()
		}

	// The header is the part that says the same event fired four hundred times,
	// which is the thing reading the lines one at a time never tells you.
	@Test
	fun theHeaderCountsWhatTheStreamContains() =
		runComposeUiTest {
			val player = FakePlayer()
			val inspector = PlayerInspector(player)

			setContent { PlayerInspectorOverlay(inspector) }

			repeat(3) { player.emit(CoreEvents.Play, PlaySource("user")) }
			player.emit(CoreEvents.Pause, PlaySource("user"))
			waitForIdle()

			onNodeWithText("4 event(s)").assertIsDisplayed()
			onNodeWithText("play×3  pause×1").assertIsDisplayed()
		}
}

private const val INITIAL_ROWS: Int = 12
private const val WORKER_TIMEOUT_SECONDS: Long = 5
private val VIEWPORT = 80.dp
