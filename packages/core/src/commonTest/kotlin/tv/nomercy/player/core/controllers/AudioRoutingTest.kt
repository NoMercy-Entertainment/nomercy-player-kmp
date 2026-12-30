// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.device.SoundOutputType
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.AudioTrackState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AlwaysVisible
import tv.nomercy.player.core.ports.AudioOutput
import tv.nomercy.player.core.ports.AudioOutputKind
import tv.nomercy.player.core.ports.AudioOutputResult
import tv.nomercy.player.core.ports.AudioOutputRouter
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.CapabilitiesProbe
import tv.nomercy.player.core.ports.NetworkMonitor
import tv.nomercy.player.core.ports.NoopWakeLock
import tv.nomercy.player.core.ports.PermissiveCapabilitiesProbe
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.StaticNetworkMonitor
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.VideoBackend
import tv.nomercy.player.core.ports.VisibilityMonitor
import tv.nomercy.player.core.ports.WakeLock
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SPEAKER = AudioOutput("0", "Built-in speaker", AudioOutputKind.SPEAKER, isDefault = true)
private val EARBUDS = AudioOutput("17", "Earbuds", AudioOutputKind.BLUETOOTH)
private val OTHER_EARBUDS = AudioOutput("18", "Earbuds", AudioOutputKind.BLUETOOTH)

// An engine that publishes two audio tracks and remembers the pick. The plain
// fake is not a VideoBackend, so a player built on it reports no tracks at all
// and a selection test against it would pass for the wrong reason.
private val TRACKS =
	listOf(
		AudioTrack(id = "1", language = "en", label = "English"),
		AudioTrack(id = "2", language = "nl", label = "Nederlands"),
	)
private val CAPTIONS = listOf(SubtitleTrack(id = "sub-1", language = "nl", label = "Nederlands"))

private class TrackedBackend(
	private val delayedSelections: Boolean = false,
) : FakeMediaBackend(),
	VideoBackend {
	private var chosen: AudioTrack? = null
	private var pendingAudio: AudioTrack? = null
	private var chosenSubtitle: SubtitleTrack? = null
	private var pendingSubtitle: SubtitleTrack? = null

	fun applySelections() {
		val previousAudio = chosen
		val previousSubtitle = chosenSubtitle
		chosen = pendingAudio
		chosenSubtitle = pendingSubtitle
		if (chosen != previousAudio) fire(CanonicalBackendEvent.AUDIO_SELECTION_APPLIED)
		if (chosenSubtitle != previousSubtitle) fire(CanonicalBackendEvent.SUBTITLE_SELECTION_APPLIED)
	}

	override fun audioTracks(): List<AudioTrack> = TRACKS

	override fun audioTrack(): AudioTrack? = chosen

	override fun audioTrack(track: AudioTrack) {
		if (delayedSelections) pendingAudio = track else chosen = track
	}

	override fun qualityLevels(): List<QualityLevel> = emptyList()

	override fun quality(): QualityLevel? = null

	override fun quality(level: QualityLevel?) = Unit

	override fun subtitleTracks(): List<SubtitleTrack> = CAPTIONS

	override fun subtitleTrack(): SubtitleTrack? = chosenSubtitle

	override fun subtitleTrack(track: SubtitleTrack?) {
		if (delayedSelections) pendingSubtitle = track else chosenSubtitle = track
	}
}

// A platform that can route audio, and one that cannot.
private class RoutingPlatform(
	private val router: AudioOutputRouter?,
) : Platform {
	override val wakeLock: WakeLock = NoopWakeLock
	override val network: NetworkMonitor = StaticNetworkMonitor()
	override val visibility: VisibilityMonitor = AlwaysVisible
	override val capabilities: CapabilitiesProbe = PermissiveCapabilitiesProbe
	override val audioOutput: AudioOutputRouter? = router
}

private class StubRouter(
	private val available: List<AudioOutput>,
	private val acceptsChoice: Boolean = true,
) : AudioOutputRouter {
	val changes = MutableSharedFlow<Unit>()
	var pickerResult = AudioOutputResult.NOT_ALLOWED

	override suspend fun selectAudioOutput(): AudioOutputResult = pickerResult

	override fun changes(): MutableSharedFlow<Unit> = changes

	var active: AudioOutput? = available.firstOrNull { it.isDefault }
		private set

	override suspend fun outputs(): List<AudioOutput> = available

	override suspend fun current(): AudioOutput? = active

	override suspend fun select(id: String): Boolean {
		val chosen: AudioOutput = available.firstOrNull { it.id == id } ?: return false
		if (!acceptsChoice) return false
		active = chosen
		return true
	}
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AudioRoutingTest {
	@Test
	fun aDeviceChangeReportsTheRefreshedOutputs() =
		runTest {
			val available = mutableListOf(SPEAKER)
			val router = StubRouter(available)
			val player =
				ComposedPlayer(backend = FakeMediaBackend(), platform = RoutingPlatform(router), scope = backgroundScope)
			val lists = mutableListOf<List<AudioOutput>>()
			player.on(CoreEvents.AudioOutputsChanged) { lists.add(it.outputs) }
			runCurrent()
			available.add(EARBUDS)
			router.changes.emit(Unit)
			runCurrent()
			assertEquals(listOf(listOf(SPEAKER, EARBUDS)), lists)
			player.dispose()
		}

	@Test
	fun openingThePickerIsNotADeviceSelection() =
		runTest {
			val router = StubRouter(listOf(SPEAKER, EARBUDS))
			router.pickerResult = AudioOutputResult.ACCEPTED
			val player = playerRouting(router)
			assertEquals(AudioOutputResult.ACCEPTED, player.selectAudioOutput())
			assertEquals(SPEAKER, player.audioOutput())
			player.dispose()
		}

	@Test
	fun aReplacementEngineGetsOnlyAChoiceThatStillExists() =
		runTest {
			val outputs = mutableListOf(SPEAKER, EARBUDS)

			fun engine() =
				object : FakeMediaBackend() {
					override val outputRouter: AudioOutputRouter = StubRouter(outputs)
				}
			val player = ComposedPlayer(backend = engine(), scope = backgroundScope, storage = InMemoryStorage())
			assertTrue(player.audioOutput(EARBUDS.id))
			player.bridge.attach(engine())
			runCurrent()
			assertEquals(EARBUDS, player.audioOutput())
			outputs.remove(EARBUDS)
			player.bridge.attach(engine())
			runCurrent()
			assertEquals(SPEAKER, player.audioOutput())
			outputs.add(EARBUDS)
			player.bridge.attach(engine())
			runCurrent()
			assertEquals(SPEAKER, player.audioOutput())
			player.dispose()
		}

	@Test
	fun losingAnOutputBeforeSetupClearsThePreferenceWithoutPausing() =
		runTest {
			val available = mutableListOf(SPEAKER, EARBUDS)
			val router = StubRouter(available)
			val engine = FakeMediaBackend()
			val player = ComposedPlayer(backend = engine, platform = RoutingPlatform(router), scope = backgroundScope)
			val routes = mutableListOf<String?>()
			player.on(CoreEvents.AudioOutputChanged) { routes.add(it.deviceId) }
			assertTrue(player.audioOutput(EARBUDS.id))
			assertTrue(player.audioOutput(EARBUDS.id))
			runCurrent()
			available.remove(EARBUDS)
			router.changes.emit(Unit)
			runCurrent()
			assertEquals(SPEAKER, player.audioOutput())
			assertEquals(0, engine.pauseCount)
			assertEquals(listOf(EARBUDS.id, null), routes)
		}

	@Test
	fun disconnectPausesPlaybackOnlyWhenConfigured() =
		runTest {
			for (pause in listOf(false, true)) {
				val available = mutableListOf(SPEAKER, EARBUDS)
				val router = StubRouter(available)
				val engine = FakeMediaBackend()
				val player =
					ComposedPlayer(
						backend = engine,
						platform = RoutingPlatform(router),
						scope = backgroundScope,
						storage = InMemoryStorage(),
					)
				player.setup(PlayerConfig(audioFocus = false, pauseOnOutputLoss = pause))
				assertTrue(player.audioOutput(EARBUDS.id))
				player.play()
				runCurrent()
				available.remove(EARBUDS)
				router.changes.emit(Unit)
				runCurrent()
				assertEquals(SPEAKER, player.audioOutput())
				assertEquals(if (pause) 1 else 0, engine.pauseCount)
				player.dispose()
			}
		}

	@Test
	fun losingAChoiceClearsItAndFollowsThePauseSetting() =
		runTest {
			for (pause in listOf(true, false)) {
				val available = mutableListOf(SPEAKER, EARBUDS)
				val router = StubRouter(available)
				val choice = OutputChoice()
				assertEquals(AudioOutputResult.ACCEPTED, choice.select(router, EARBUDS.id))
				available.remove(EARBUDS)
				assertEquals(pause, choice.checkLoss(router, PlayerConfig(pauseOnOutputLoss = pause)))
				assertEquals(SPEAKER, router.current())
				assertFalse(choice.checkLoss(router, PlayerConfig()))
				assertNull(choice.id)
			}
		}

	@Test
	fun changingOutputRequestsAnotherDeviceReview() =
		runTest {
			val reviewed = CompletableDeferred<SoundOutputType?>()
			val facts = UnaskedDeviceHost.soundOutput().copy(type = SoundOutputType.BLUETOOTH)
			val earbuds = EARBUDS.copy(formats = facts)
			val player =
				object : ComposedPlayer(
					backend = FakeMediaBackend(),
					platform = RoutingPlatform(StubRouter(listOf(SPEAKER, earbuds))),
					scope = backgroundScope,
				) {
					override suspend fun onDeviceChanged() {
						reviewed.complete(deviceHost()?.soundOutput()?.type)
					}
				}
			assertTrue(player.audioOutput(EARBUDS.id))
			assertEquals(SoundOutputType.BLUETOOTH, withTimeout(2_000) { reviewed.await() })
			player.dispose()
		}

	@Test
	fun aPreferenceIsSeparateFromWhatPlays() {
		val kind: SoundOutputType = AudioOutputKind.HEADPHONES
		val wired = AudioOutput("3", "Jack", kind, isChosen = true)
		assertTrue(wired.isChosen)
		assertFalse(wired.isInUse)
		assertNull(wired.formats)
	}

	@Test
	fun aRefusalHasAReasonAndReachesTheWarningChannel() =
		runTest {
			val player = playerRouting(StubRouter(listOf(SPEAKER)))
			val warnings = mutableListOf<String>()
			player.on(CoreEvents.Warning) { warnings += it.code }
			assertFalse(player.audioOutput(EARBUDS.id))
			assertEquals(AudioOutputResult.GONE, player.lastAudioOutputResult)
			assertEquals(AudioOutputResult.NOT_ALLOWED, player.selectAudioOutput())
			assertEquals(listOf("core:policy/audioOutputGone", "core:policy/audioOutputPickerUnsupported"), warnings)
		}

	@Test
	fun setupCanReplaceOrRemoveTheRouter() =
		runTest {
			val player = playerRouting(StubRouter(listOf(SPEAKER)))
			player.setup(PlayerConfig(audioOutputRouter = { StubRouter(listOf(EARBUDS)) }))
			assertTrue(player.audioOutput(EARBUDS.id))
			assertEquals(EARBUDS, player.audioOutput())
			player.dispose()
			val disabled = playerRouting(StubRouter(listOf(SPEAKER)))
			disabled.setup(PlayerConfig(audioOutputRouter = { null }))
			assertEquals(emptyList(), disabled.audioOutputs())
			disabled.dispose()
		}

	@Test
	fun subtitleEventOnItemChange() =
		runTest {
			val backend = TrackedBackend()
			val player = ComposedPlayer(backend = backend, video = backend)
			val items =
				listOf("one", "two", "three").map {
					tv.nomercy.player.testing
						.TestItem(it, "/$it")
				}
			player.queue(items)
			player.seekToIndex(1)
			player.subtitle(CAPTIONS.first())
			val seen = mutableListOf<Double?>()
			val announcements = mutableListOf<Boolean>()
			player.on(CoreEvents.Subtitle) {
				seen += it.track
				announcements += player.queue.isItemSubtitleAnnouncement(it)
				assertFalse(player.queue.isItemSubtitleAnnouncement(it.copy()))
			}
			player.seekToIndex(2)
			assertEquals(listOf<Double?>(0.0), seen)
			player.subtitle(null)
			seen.clear()
			player.seekToIndex(3)
			assertEquals(listOf<Double?>(null), seen)
			assertEquals(listOf(true, false, true), announcements)
		}

	private fun playerRouting(router: AudioOutputRouter?): ComposedPlayer =
		ComposedPlayer(backend = FakeMediaBackend(), platform = RoutingPlatform(router), storage = InMemoryStorage())

	@Test
	fun theOutputsAreWhateverThePlatformFound() =
		runTest {
			val player: ComposedPlayer = playerRouting(StubRouter(listOf(SPEAKER, EARBUDS)))

			assertEquals(listOf(SPEAKER, EARBUDS), player.audioOutputs())
			assertEquals(SPEAKER, player.audioOutput())
		}

	@Test
	fun choosingAnOutputMovesTheSound() =
		runTest {
			val router = StubRouter(listOf(SPEAKER, EARBUDS))
			val player: ComposedPlayer = playerRouting(router)

			assertTrue(player.audioOutput("17"))

			assertEquals(EARBUDS, player.audioOutput())
		}

	@Test
	fun twoDevicesWithOneNameAreStillTwoDevices() =
		runTest {
			// Identical earbuds are the everyday case, and a router keying on the
			// name would send audio to whichever it found first.
			val router = StubRouter(listOf(SPEAKER, EARBUDS, OTHER_EARBUDS))
			val player: ComposedPlayer = playerRouting(router)

			player.audioOutput("18")

			assertEquals(OTHER_EARBUDS, player.audioOutput())
			assertEquals("18", player.audioOutput()?.id)
		}

	@Test
	fun aPlatformThatRefusesTheChoiceSaysSoRatherThanThrowing() =
		runTest {
			// iOS routes audio by policy and treats a preference as a suggestion, so
			// 'your choice did not take' is an ordinary outcome rather than an
			// exceptional one.
			val player: ComposedPlayer = playerRouting(StubRouter(listOf(SPEAKER, EARBUDS), acceptsChoice = false))

			assertFalse(player.audioOutput("17"))

			assertEquals(SPEAKER, player.audioOutput())
		}

	@Test
	fun choosingSomethingThatIsNotThereIsFalseNotACrash() =
		runTest {
			val player: ComposedPlayer = playerRouting(StubRouter(listOf(SPEAKER)))

			assertFalse(player.audioOutput("a device that went away"))
		}

	@Test
	fun aPlatformThatCannotRouteAudioAnswersEmptyRatherThanFailing() =
		runTest {
			val player: ComposedPlayer = playerRouting(null)

			assertEquals(emptyList(), player.audioOutputs())
			assertNull(player.audioOutput())
			assertFalse(player.audioOutput("17"))
		}

	@Test
	fun anEngineDefaultIsReportedWithoutMakingItAManualPick() {
		val backend = TrackedBackend(delayedSelections = true)
		val player = ComposedPlayer(backend = backend, video = backend)
		val picks = mutableListOf<String>()
		player.on(CoreEvents.AudioTrackState) { picks += it.state }
		backend.audioTrack(TRACKS.last())
		backend.applySelections()

		assertEquals(TRACKS.last(), player.audioTrack())
		assertEquals(AudioTrackState.DEFAULT, player.audioTrackMode())
		assertEquals(emptyList(), picks)
	}

	@Test
	fun anAudioTrackStartsOutTheEnginesChoiceNotTheViewers() {
		// The distinction a chrome needs to decide whether to show a tick beside
		// a language: DEFAULT means the engine picked, which is usually the
		// item's first track and not a decision anyone made.
		assertEquals(AudioTrackState.DEFAULT, ComposedPlayer(backend = FakeMediaBackend()).audioTrackMode())
	}

	@Test
	fun choosingATrackMakesTheModeManualAndSaysSo() =
		runTest {
			val player = ComposedPlayer(backend = FakeMediaBackend())
			val announced: MutableList<Any?> = mutableListOf()
			player.on(CoreEvents.AudioTrackState) { announced += it.state }

			player.audioTrack(AudioTrack(id = "2", language = "nl", label = "Nederlands"))

			assertEquals(AudioTrackState.MANUAL, player.audioTrackMode())
			val expected: List<Any?> = listOf("manual")
			assertEquals(expected, announced)
		}

	@Test
	fun choosingATrackByIndexIsTheSameChoice() =
		runTest {
			// The contract's writer half of audioTrackMode. A language menu holds the
			// list it drew and the row that was touched, not the track object.
			val backend = TrackedBackend()
			val player = ComposedPlayer(backend = backend, video = backend)

			player.audioTrackMode(1)

			assertEquals(AudioTrackState.MANUAL, player.audioTrackMode())
			assertEquals("nl", player.audioTrack()?.language)
		}

	@Test
	fun selectionEventsReportTracksAfterTheBackendAppliesThem() =
		runTest {
			val backend = TrackedBackend(delayedSelections = true)
			val player = ComposedPlayer(backend = backend, video = backend)
			val audioSeen = mutableListOf<AudioTrack?>()
			val subtitleSeen = mutableListOf<SubtitleTrack?>()
			player.on(CoreEvents.AudioTrack) { audioSeen += player.audioTrack() }
			player.on(CoreEvents.Subtitle) { subtitleSeen += player.subtitle() }

			player.audioTrack(TRACKS[1])
			player.subtitle(CAPTIONS[0])
			assertEquals(emptyList(), audioSeen)
			assertEquals(emptyList(), subtitleSeen)
			backend.applySelections()

			assertEquals(TRACKS[1], audioSeen.last())
			assertEquals(CAPTIONS[0], subtitleSeen.last())
		}
}
