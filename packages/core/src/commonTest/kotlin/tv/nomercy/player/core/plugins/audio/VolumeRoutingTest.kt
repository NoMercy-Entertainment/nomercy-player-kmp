// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.audio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.dsp.EqBands
import tv.nomercy.player.core.dsp.EqPreset
import tv.nomercy.player.core.dsp.EqPresets
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.MuteChange
import tv.nomercy.player.core.events.VolumeChange
import tv.nomercy.player.core.plugins.cast.RecordingVolume
import tv.nomercy.player.testing.FakePlayer
import tv.nomercy.player.testing.FakeStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class VolumeRoutingTest {
	@Test
	fun restoresStoredVolumeAndMuteBeforeAnyVolumeEvent() =
		runTest {
			val storage = FakeStorage()
			storage.set("nmplayer-volume-memory-volume", """{"level":37,"muted":true}""")
			val output = RecordingVolume()
			val player = FakePlayer(scope = backgroundScope, rootStorage = storage)
			player.plugins.register(VolumeMemoryPlugin(output))
			runCurrent()
			assertEquals(listOf("volume:37", "mute"), output.calls)
		}

	private val curve =
		EqBands.DEFAULT.mapIndexed { index, band ->
			band.copy(gainDb = -3.0, bandwidth = 1.5 + index / 10.0)
		}

	// sound-queue/eq-band-q-type-not-applied
	@Test
	fun restoreAndResetReplaceEveryBandOnTheGraph() =
		runTest {
			val storage = FakeStorage()
			val graph = FakeDspGraph()
			val equalizer = EqualizerPlugin(graph, EqualizerOptions(persistKey = "curve"))
			FakePlayer(scope = backgroundScope, rootStorage = storage).plugins.register(equalizer)
			runCurrent()
			val custom = EqPreset(name = "Room", bands = curve)
			equalizer.addCustomPreset(custom)
			equalizer.preset(custom.name)
			runCurrent()
			equalizer.save()

			val restoredGraph = FakeDspGraph()
			val restored = EqualizerPlugin(restoredGraph, EqualizerOptions(persistKey = "curve"))
			FakePlayer(scope = backgroundScope, rootStorage = storage).plugins.register(restored)
			runCurrent()
			assertEquals(curve, restoredGraph.installedBands)
			restored.reset()
			assertEquals(EqBands.DEFAULT, restoredGraph.installedBands)
		}

	// sound-queue/eq-preset-name-override
	@Test
	fun aSavedCurveWinsWhenItsNameMatchesABuiltIn() {
		val graph = FakeDspGraph()
		val equalizer = EqualizerPlugin(graph)
		val name = EqPresets.ROCK.name
		equalizer.addCustomPreset(EqPreset(name = name, bands = curve))
		equalizer.preset(name)
		assertEquals(curve, graph.installedBands)
		assertEquals(curve, equalizer.presets().single { it.name == name }.bands)
		equalizer.removePreset(name)
		equalizer.preset(name)
		assertEquals(EqPresets.ROCK.bands, graph.installedBands)
	}

	// sound-queue/mixer-api-names-differ
	@Test
	fun explicitSaveRestoresTheMutedMixerAndItsChosenGain() =
		runTest {
			val storage = FakeStorage()
			val options = MixerOptions(persistKey = "mix")
			val mixer = MixerPlugin(RecordingGraph(), options)
			FakePlayer(scope = backgroundScope, rootStorage = storage).plugins.register(mixer)
			runCurrent()
			mixer.gain(-6.0)
			mixer.muted(true)
			runCurrent()
			storage.entries.clear()
			mixer.save()
			runCurrent()

			val graph = RecordingGraph()
			val restored = MixerPlugin(graph, options)
			FakePlayer(scope = backgroundScope, rootStorage = storage).plugins.register(restored)
			runCurrent()
			assertTrue(restored.muted())
			assertEquals(-6.0, restored.gain())
			assertEquals(0.0, graph.preGains.last())
		}

	private fun TestScope.reload(
		level: Int,
		muted: Boolean,
	): List<String> {
		val storage = FakeStorage()
		val first = FakePlayer(scope = backgroundScope, rootStorage = storage)
		first.plugins.register(VolumeMemoryPlugin(RecordingVolume()))
		runCurrent()
		first.emit(CoreEvents.Volume, VolumeChange(level))
		runCurrent()
		if (muted) first.emit(CoreEvents.Mute, MuteChange(true))
		runCurrent()

		val output = RecordingVolume()
		FakePlayer(scope = backgroundScope, rootStorage = storage).plugins.register(VolumeMemoryPlugin(output))
		runCurrent()
		return output.calls
	}

	// sound-queue/volume-memory-saves-muted-zero
	@Test
	fun reloadingAMutedPlayerRestoresTheChosenLevelBeforeMute() =
		runTest {
			assertEquals(listOf("volume:37", "mute"), reload(37, muted = true))
		}

	// sound-queue/volume-old-scale-misread
	@Test
	fun onePercentStaysOnePercentAfterReload() =
		runTest {
			assertEquals(listOf("volume:1"), reload(1, muted = false))
		}
}
