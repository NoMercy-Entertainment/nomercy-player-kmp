// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.AudioTrackState
import tv.nomercy.player.core.ports.AlwaysVisible
import tv.nomercy.player.core.ports.AudioOutput
import tv.nomercy.player.core.ports.AudioOutputKind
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

class AudioRoutingTest {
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
		ComposedPlayer(backend = FakeMediaBackend(), platform = RoutingPlatform(router))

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
