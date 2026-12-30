// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.drm.DrmConfig
import tv.nomercy.player.core.drm.DrmEvents
import tv.nomercy.player.core.drm.DrmPlugin
import tv.nomercy.player.core.drm.DrmScheme
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.plugin.ChromeContribution
import tv.nomercy.player.core.plugin.ChromeSlot
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginErrorCodes
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugins.audio.BandEnergies
import tv.nomercy.player.core.plugins.audio.FakeDspGraph
import tv.nomercy.player.core.plugins.audio.SpectrumPlugin
import tv.nomercy.player.core.plugins.audio.VisualizationFrame
import tv.nomercy.player.core.plugins.canvas.CanvasOptions
import tv.nomercy.player.core.plugins.canvas.CanvasPlugin
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Clock
import tv.nomercy.player.core.ports.DefaultPreloadStrategy
import tv.nomercy.player.core.ports.GaplessTransitionStrategy
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.core.ports.UnconfiguredPlatform
import tv.nomercy.player.core.ports.WakeLock
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class PlaybackPanel(
	private val positions: MutableList<Double>,
) : Plugin<Unit>() {
	companion object Manifest : PluginManifest {
		override val id = "playback-panel"
		override val version = "1.0.0"
		override val contributions =
			listOf(
				object : ChromeContribution {
					override val slot = ChromeSlot.Transport
				},
			)
	}

	override val manifest: PluginManifest get() = Manifest

	override fun use() {
		on(CoreEvents.Seeked) { positions += it.time }
	}
}

private class PlaybackScreen : Platform by UnconfiguredPlatform {
	override val wakeLock =
		object : WakeLock {
			private var held = false

			override suspend fun acquire() {
				held = true
			}

			override suspend fun release() {
				held = false
			}

			override fun isHeld() = held

			override fun isSupported() = true
		}
}

class PlayerLifetimeTest {
	private val positions = mutableListOf<Double>()
	private val backend = FakeMediaBackend()
	private val clip = TestItem("dawn", url = "https://example.com/dawn.mp4")

	private suspend fun TestScope.openPlayer(): ComposedPlayer =
		ComposedPlayer(backend, scope = backgroundScope).also { it.setup() }

	// controls-1/remount-removes-listeners
	@Test
	fun oneSeekReachesOnlyTheLastOverlayAfterRepeatedReopens() =
		runTest {
			val player = openPlayer()
			repeat(4) {
				val panel = PlaybackPanel(positions)
				player.addPlugin(panel)
				player.removePlugin(panel)
			}
			player.addPlugin(PlaybackPanel(positions))
			player.emit(CoreEvents.Seeked, SeekPosition(38.5))

			assertEquals(listOf(38.5), positions)
			player.dispose()
		}

	// controls-1/remount-removes-plugins
	@Test
	fun reopeningTheBarReplacesBothItsControlsAndDrawingSurface() =
		runTest {
			val player = openPlayer()
			val controls = PlaybackPanel(positions)
			val canvas = CanvasPlugin<StringBuilder>()
			player.addPlugin(controls)
			player.addPlugin(canvas)
			canvas.mount(320.0, 40.0)
			player.removePlugin(canvas)
			player.removePlugin(controls)
			assertNull(canvas.bounds.value)
			assertTrue(player.contributions(ChromeSlot.Transport).isEmpty())

			val replacement = CanvasPlugin<StringBuilder>()
			player.addPlugin(PlaybackPanel(positions))
			player.addPlugin(replacement)
			replacement.mount(320.0, 40.0)
			replacement.tick(20)

			assertEquals(1L, replacement.ticks.value)
			assertEquals(PlaybackPanel.id, player.contributions(ChromeSlot.Transport).single().pluginId)
			player.dispose()
		}

	// controls-2/duplicate-registration-on-remount
	@Test
	fun aReopenedViewHasOneControlAndOneResponsePerEvent() =
		runTest {
			val player = openPlayer()
			repeat(2) { index ->
				val panel = PlaybackPanel(positions)
				player.addPlugin(panel)
				assertEquals(panel.id, player.contributions(ChromeSlot.Transport).single().pluginId)
				player.emit(CoreEvents.Seeked, SeekPosition(index.toDouble()))
				player.removePluginById(panel.id)
			}

			assertEquals(listOf(0.0, 1.0), positions)
			player.dispose()
		}

	// system-setup/duplicate-plugin-no-crash
	@Test
	fun registeringAnInstalledControlAgainKeepsOneWorkingInstance() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val original = PlaybackPanel(positions)
			player.addPlugin(original)
			player.setup()
			val failure = assertFailsWith<PlayerError> { player.addPlugin(PlaybackPanel(positions)) }
			assertEquals(PluginErrorCodes.DUPLICATE_ID, failure.code)
			assertEquals(original.id, failure.context["id"])
			assertEquals(original.id, player.contributions(ChromeSlot.Transport).single().pluginId)
			player.emit(CoreEvents.Seeked, SeekPosition(12.0))

			assertSame(original, player.getPlugin(original.id))
			assertEquals(listOf(12.0), positions)
			player.dispose()
		}

	// system-setup/declared-options-act
	@Test
	fun playbackUsesTheSelectedDisplayAudioSeekAndProtectionOptions() =
		runTest {
			val window = TimeRange(45.0, 60.0)
			val engine =
				object : FakeMediaBackend() {
					override fun seekableRanges() = listOf(window)
				}
			val player = ComposedPlayer(engine, scope = backgroundScope)
			val blocked = mutableListOf<DrmScheme>()
			val volumes = mutableListOf<Int>()
			player.on(DrmEvents.UnsupportedOnPlayer) { blocked += it.scheme }
			player.on(CoreEvents.Volume) { volumes += it.level }
			player.setup()
			player.addPlugin(DrmPlugin(DrmConfig(DrmScheme.WIDEVINE)))
			val canvas = CanvasPlugin<StringBuilder>(CanvasOptions(fps = 10))
			player.addPlugin(canvas)
			canvas.mount(640.0, 360.0)
			repeat(11) { canvas.tick(20) }
			player.volume(35, ActionOptions(silent = true))

			assertEquals(listOf(DrmScheme.WIDEVINE), blocked)
			assertEquals(listOf(window), player.seekable())
			assertEquals(3L, canvas.ticks.value)
			assertEquals(listOf(9.0), syntheticFrames())
			assertEquals(35, player.volume())
			assertTrue(volumes.isEmpty(), "restoring volume announced a user change")
			player.dispose()
		}

	private fun syntheticFrames(): List<Double> {
		val graph = FakeDspGraph()
		val spectrum = SpectrumPlugin(graph)
		val times = mutableListOf<Double>()
		val bands = BandEnergies(0.0, 0.0, 0.0)
		val frame =
			VisualizationFrame(
				frequency = DoubleArray(8),
				waveform = DoubleArray(8),
				time = 1.0,
				deltaMs = 16.0,
				energy = 0.0,
				bandEnergies = bands,
				sampleRate = 48_000,
				binHz = 11.7,
				peakHz = 0.0,
				peakBandEnergies = bands,
			)
		val subscription = spectrum.onFrame { times += it.time }
		spectrum.syntheticMode(true)
		graph.pushFrame(frame)
		spectrum.pushFrame(frame.copy(time = 9.0))
		subscription.dispose()
		return times
	}

	// system-setup/defaults-on-the-class
	@Test
	fun selectingAnItemWithDefaultStrategiesStartsPlayback() =
		runTest {
			val player = openPlayer()
			player.queue(listOf(clip))
			player.item(clip.id)

			assertTrue(player.preloadStrategy() is DefaultPreloadStrategy)
			assertTrue(player.transitionStrategy() is GaplessTransitionStrategy)
			assertEquals(clip.url, backend.loadedUrls.last())
			assertEquals(PlayState.PLAYING, player.playState())
			player.dispose()
		}

	// system-setup/failures-recorded
	@Test
	fun aFailedStopKeepsTheOriginalEngineCauseInDiagnostics() =
		runTest {
			val reports = mutableListOf<PlayerError>()
			val context = PlayerContext(backend = ThrowsOnStopBackend())
			val lifecycle = LifecycleController(context, null) { reports += it }
			lifecycle.setup()
			lifecycle.dispose()

			val failure = reports.single()
			assertEquals("core:lifecycle/cleanup-failed", failure.code)
			assertEquals("backend", failure.context["step"])
			assertEquals("the engine was already gone", failure.cause?.message)
			assertEquals(PlayerPhase.DISPOSED, context.phase)
		}

	// system-setup/metrics-move
	@Test
	fun theSessionReportsStartupStallsFramesAndBitrateTogether() =
		runTest {
			val clock =
				object : Clock {
					override fun now() = testScheduler.currentTime
				}
			val player = ComposedPlayer(backend, clock = clock, scope = backgroundScope)
			player.setup()
			player.emit(CoreEvents.Item, ItemChange(item = clip, index = 0))
			testScheduler.advanceTimeBy(500)
			player.emit(CoreEvents.FirstFrame, Unit)
			backend.fire(CanonicalBackendEvent.WAITING)
			testScheduler.advanceTimeBy(2_000)
			backend.fire(CanonicalBackendEvent.PLAYING)
			player.recordMetric(Metric.TOTAL_FRAMES, 120.0)
			player.recordMetric(Metric.DROPPED_FRAMES, 3.0)
			player.recordMetric(Metric.BITRATE, 800_000.0)

			val sample = player.metrics()
			assertEquals(0.5, sample.startupSeconds)
			assertEquals(1.0, sample.bufferingEvents)
			assertEquals(2.0, sample.bufferingSeconds)
			assertEquals(120.0, sample.totalFrames)
			assertEquals(3.0, sample.droppedFrames)
			assertEquals(800_000.0, sample.bitrate)
			player.dispose()
		}

	// system-setup/ready-and-complete-events
	@Test
	fun readyFiresOnceBeforePlaybackAndEndedFiresAtTheLastItem() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val events = mutableListOf<String>()
			player.on(CoreEvents.Ready) { events += player.phase().name }
			player.on(CoreEvents.Ended) { events += "ended" }

			player.setup()
			player.ready().await()
			player.queue(listOf(clip))
			player.play()
			assertEquals(listOf("READY"), events)
			backend.fire(CanonicalBackendEvent.ENDED)

			assertEquals(listOf("READY", "ended"), events)
			assertEquals(PlayState.PAUSED, player.playState())
			player.dispose()
		}

	// system-setup/stage-error-tier
	@Test
	fun aFatalSetupReportReachesTheFatalListenerInTheErrorState() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val observed = mutableListOf<Pair<String, PlayState>>()
			val fault = PlayerError("core:setup/failed", ErrorScope.core(), Severity.FATAL)
			player.on(CoreEvents.Fatal) { observed += it.code to player.playState() }
			player.on(CoreEvents.Error) { observed += "ordinary" to player.playState() }
			player.on(CoreEvents.SetupStart) { player.report(fault) }

			player.setup()

			assertEquals(listOf(fault.code to PlayState.ERROR), observed)
			player.dispose()
		}

	// system-setup/buffering-releases-screen
	@Test
	fun bufferingCannotKeepTheScreenAwakeAfterPauseOrClose() =
		runTest {
			val screen = PlaybackScreen()
			val player = ComposedPlayer(backend, platform = screen, scope = backgroundScope)
			player.queue(listOf(clip))
			player.setup()
			player.play()
			testScheduler.runCurrent()
			assertTrue(screen.wakeLock.isHeld())

			backend.fire(CanonicalBackendEvent.WAITING)
			player.pause()
			testScheduler.runCurrent()
			assertFalse(screen.wakeLock.isHeld())

			player.play()
			testScheduler.runCurrent()
			assertTrue(screen.wakeLock.isHeld())
			backend.fire(CanonicalBackendEvent.WAITING)
			player.dispose()
			testScheduler.runCurrent()
			assertFalse(screen.wakeLock.isHeld())
		}
}
