// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.input

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import tv.nomercy.player.core.device.DeviceCapabilities
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.core.input.keyCombo
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.testing.FakeStorage
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import tv.nomercy.player.video.touch.TouchZoneOptions
import tv.nomercy.player.video.touch.TouchZonesPlugin
import kotlin.test.Test
import kotlin.test.assertEquals

class SeekStepTest {
	private class Device(
		override val formFactor: FormFactor,
	) : DeviceCapabilities {
		override val hasDpad: Boolean = formFactor == FormFactor.Tv
		override val hasTouch: Boolean = false
		override val hasPointer: Boolean = !hasDpad
		override val hasHardwareVolumeKeys: Boolean = false
		override val hasHdrDisplay: Boolean = false
	}

	@Test
	fun thePrivateDesktopHandlerReadsItsPlayerEvenWithoutPluginRegistration() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, storage = FakeStorage())
			player.setup(PlayerConfig(seekStep = 15.0))
			player.queue(listOf(VideoItem("film")))
			player.play()
			val commands = playerCommandsOf(player, this)
			val keys = VideoKeyHandlerPlugin(commands, Device(FormFactor.Desktop), cooldownMs = 0) { 0L }
			keys.use()
			backend.tick(30.0)
			keys.handle(PlayerKey.Right)
			yield()
			player.seekStep(20.0)
			keys.handle(PlayerKey.MediaRewind)
			yield()
			assertEquals(listOf(45.0, 25.0), backend.seekedTo.takeLast(2))
			player.dispose()
		}

	@Test
	fun aCustomStepLeavesModifiersAndQuickSkipsAlone() {
		val recorder = RecordingPlayerCommands(step = 15.0)
		val keys = VideoKeyHandlerPlugin(recorder.commands, Device(FormFactor.Desktop), cooldownMs = 0) { 0L }
		keys.use()
		keys.handle(PlayerKey.Right)
		keys.handle(keyCombo(PlayerKey.Right.combo, shift = true))
		keys.handle(keyCombo(PlayerKey.Right.combo, alt = true))
		keys.handle(keyCombo(PlayerKey.Right.combo, ctrl = true))
		keys.handle(keyCombo("3"))
		keys.handle(PlayerKey.ColorBlue)
		assertEquals(listOf(15f, 3f, 10f, 60f, 30f, 120f), recorder.seeks)
	}

	@Test
	fun desktopArrowsAndMediaKeysReadTheStepOnEachPress() =
		runTest {
			checkSteps { player, recorder ->
				val keys = VideoKeyHandlerPlugin(recorder.commands, Device(FormFactor.Desktop), cooldownMs = 0) { 0L }
				player.addPlugin(keys)
				checkWhilePlaying(player) {
					checkBothDirections(recorder, keys, PlayerKey.Right, PlayerKey.Left)
					checkBothDirections(recorder, keys, PlayerKey.MediaFastForward, PlayerKey.MediaRewind)
				}
			}
		}

	@Test
	fun remoteArrowsFollowPlaybackUnlessGivenAnExplicitTen() =
		runTest {
			checkSteps { player, recorder ->
				val remote = Device(FormFactor.Tv)
				val keys = TvKeyHandlerPlugin(recorder.commands, remote, { 0L }, cooldownMs = 0)
				player.addPlugin(keys)
				checkWhilePlaying(player) {
					checkBothDirections(recorder, keys, PlayerKey.Right, PlayerKey.Left)
				}
				player.removePlugin(keys)
				val fixed = TvKeyHandlerPlugin(recorder.commands, remote, { 0L }, TvKeyHandlerOptions(arrowSeekSeconds = 10))
				player.addPlugin(fixed)
				fixed.handle(PlayerKey.Right)
				assertEquals(10f, recorder.seeks.last())
			}
		}

	@Test
	fun doubleTapsFollowPlaybackUnlessGivenAnExplicitTen() =
		runTest {
			checkSteps { player, recorder ->
				val zones = TouchZonesPlugin(recorder.commands)
				player.addPlugin(zones)
				checkWhilePlaying(player) {
					doubleTap(zones, 0.9f)
					doubleTap(zones, 0.1f)
					assertDistances(recorder)
				}
				player.removePlugin(zones)
				val fixed = TouchZonesPlugin(recorder.commands, TouchZoneOptions(seekSeconds = 10.0))
				player.addPlugin(fixed)
				doubleTap(fixed, 0.9f)
				assertEquals(10f, recorder.seeks.last())
			}
		}

	private fun doubleTap(
		zones: TouchZonesPlugin,
		x: Float,
	) {
		zones.tap(x, 0.5f, 0L)
		zones.tap(x, 0.5f, 120L)
	}

	private var expected: Float = 0f

	private fun checkWhilePlaying(
		player: NMVideoPlayer,
		check: () -> Unit,
	) {
		assertEquals(expected.toDouble(), player.stateFlow.value.seekStep)
		check()
		if (expected == 10f) {
			player.seekStep(20.0)
			expected = 20f
			assertEquals(20.0, player.stateFlow.value.seekStep)
			check()
		}
	}

	private fun checkBothDirections(
		recorder: RecordingPlayerCommands,
		keys: VideoKeyHandlerPlugin,
		ahead: PlayerKey,
		back: PlayerKey,
	) {
		keys.handle(ahead)
		keys.handle(back)
		assertDistances(recorder)
	}

	private fun assertDistances(recorder: RecordingPlayerCommands) {
		assertEquals(listOf(expected, -expected), recorder.seeks.takeLast(2))
	}

	private suspend fun checkSteps(check: suspend (NMVideoPlayer, RecordingPlayerCommands) -> Unit) {
		for (step in listOf(15.0, 10.0)) {
			val player = NMVideoPlayer(FakeVideoBackend(), storage = FakeStorage())
			player.setup(PlayerConfig(seekStep = step))
			player.queue(listOf(VideoItem("film")))
			player.play()
			expected = step.toFloat()
			check(player, RecordingPlayerCommands())
			player.dispose()
		}
	}

	@Test
	fun invalidSetupAndRepeatedOrInvalidWritesAreSilent() =
		runTest {
			val player = NMVideoPlayer(FakeVideoBackend(), storage = FakeStorage())
			val changes = mutableListOf<Double>()
			player.on(CoreEvents.SeekStep) { changes += it.seconds }
			player.setup(PlayerConfig(seekStep = Double.NaN))
			assertEquals(10.0, player.seekStep())
			player.seekStep(12.5)
			listOf(12.5, 0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach {
				player.seekStep(it)
			}
			assertEquals(listOf(12.5), changes)
			assertEquals(12.5, player.seekStep())
			player.dispose()
		}
}
