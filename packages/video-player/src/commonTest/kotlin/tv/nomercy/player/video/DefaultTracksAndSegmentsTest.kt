// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// A foreign-language film opened with subtitles off, because
// defaultSubtitleLanguage and defaultAudioLanguage did not exist and nothing
// matched a language tag anywhere. The fallback order is the part that gets
// guessed wrong, so it is enumerated here rather than sampled.
class DefaultTracksAndSegmentsTest {
	private fun subtitles(vararg tags: String): List<SubtitleTrack> =
		tags.map { SubtitleTrack(id = it, language = it, label = it) }

	private fun audio(vararg tags: String): List<AudioTrack> = tags.map { AudioTrack(id = it, language = it, label = it) }

	private fun TestScope.player(
		config: PlayerConfig,
		subtitleTracks: List<SubtitleTrack> = emptyList(),
		audioTracks: List<AudioTrack> = emptyList(),
	): NMVideoPlayer {
		val backend = FakeVideoBackend()
		backend.subtitleTracks = subtitleTracks
		backend.audio = audioTracks
		val subject = NMVideoPlayer(backend, backend, backgroundScope)
		backgroundScope.launch { subject.setup(config) }
		runCurrent()
		subject.emit(CoreEvents.MediaReady, Unit)
		// Again, because choosing the default AUDIO track is deferred where
		// choosing the default subtitle is not: the audio setter carries a
		// cancellable before-hook and so it suspends, and the reference's
		// _applyDefaultTracks is a void method that does not await it either.
		// Without this the assertion reads the engine's own pick and calls it
		// the host's.
		runCurrent()
		return subject
	}

	@Test
	fun anExactTagWins() =
		runTest {
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "nl"), subtitles("en", "nl", "de"))

			assertEquals("nl", subject.subtitle()?.language)
		}

	@Test
	fun aPrefixMatchIsTakenWhenNoTagIsExact() =
		runTest {
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "en"), subtitles("nl", "en-US"))

			assertEquals("en-US", subject.subtitle()?.language)
		}

	@Test
	fun theMatchAlsoRunsTheOtherDirection() =
		runTest {
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "en-GB"), subtitles("de", "en"))

			assertEquals("en", subject.subtitle()?.language)
		}

	@Test
	fun anExactMatchLaterInTheListStillBeatsAnEarlierPrefixMatch() =
		runTest {
			// The fallback order, stated. A first-match-wins loop would pick en-US.
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "en"), subtitles("en-US", "en"))

			assertEquals("en", subject.subtitle()?.language)
		}

	@Test
	fun theFullTrackBeatsASignTrackListedFirstInTheSameLanguage() =
		runTest {
			val tracks: List<SubtitleTrack> =
				listOf(
					SubtitleTrack(id = "en-sign", language = "en", label = "English (Signs)"),
					SubtitleTrack(id = "en-full", language = "en", label = "English (Full)"),
				)
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "en"), tracks)

			assertEquals("en-full", subject.subtitle()?.id)
		}

	@Test
	fun aPlainlyLabelledTrackBeatsASignAndAForcedTrackListedFirst() =
		runTest {
			val tracks: List<SubtitleTrack> =
				listOf(
					SubtitleTrack(id = "en-sign", language = "en", label = "English (Signs)"),
					SubtitleTrack(id = "en-forced", language = "en", label = "English", forced = true),
					SubtitleTrack(id = "en-plain", language = "en", label = "English"),
				)
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "en"), tracks)

			assertEquals("en-plain", subject.subtitle()?.id)
		}

	@Test
	fun theTagIsMatchedWithoutRegardToCase() =
		runTest {
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "EN"), subtitles("de", "en"))

			assertEquals("en", subject.subtitle()?.language)
		}

	@Test
	fun noMatchLeavesTheSelectionAlone() =
		runTest {
			// A viewer who asked for French on a film that has none is not owed an
			// error, and turning captions off to signal the miss would make the
			// absence worse than it is.
			val subject = player(PlayerConfig(defaultSubtitleLanguage = "fr"), subtitles("en", "nl"))

			assertNull(subject.subtitle())
		}

	@Test
	fun anEngineThatAppliesTheSubtitleLaterStillRemembersTheChoice() =
		runTest {
			val backend =
				object : FakeVideoBackend() {
					var pending: SubtitleTrack? = null

					override fun subtitleTrack(track: SubtitleTrack?) {
						pending = track
					}
				}
			backend.subtitleTracks = subtitles("nl")
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			player.setup()
			player.queue(listOf(TestItem("first"), TestItem("second")))
			player.play()
			runCurrent()
			player.subtitle(0)
			backend.chosenSubtitle = backend.pending
			backend.fire("subtitleselectionapplied", null)
			backend.pending = null
			backend.chosenSubtitle = null
			backend.subtitleTracks = subtitles("en", "nl")

			player.next()
			runCurrent()

			assertEquals("nl", backend.pending?.language)
		}

	@Test
	fun explicitSubtitlesAndQualityReturnAfterAnItemWithoutEither() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, backgroundScope)
			val chosen = QualityLevel(720, 3_000_000, "avc1")
			val levels = mutableListOf<Int>()
			player.on(VideoEvents.Levels) { levels += it.levels.size }
			player.setup()
			player.queue(listOf(TestItem("first"), TestItem("gap"), TestItem("third")))
			backend.subtitleTracks = subtitles("nl")
			backend.levels = listOf(chosen)
			player.play()
			runCurrent()
			player.subtitle(0)
			player.quality(0)

			backend.chosenSubtitle = null
			backend.quality(null)
			backend.subtitleTracks = emptyList()
			backend.levels = emptyList()
			player.next()
			runCurrent()
			assertEquals(0, levels.last())

			val replacement = chosen.copy(bitrate = 2_500_000)
			backend.levels = listOf(replacement)
			backend.subtitleTracks = subtitles("en", "nl")
			player.next()
			runCurrent()
			assertEquals("nl", player.subtitle()?.language)
			assertEquals(replacement, player.quality())
		}

	@Test
	fun explicitOffWinsOverTheDefaultOnTheNextTitle() =
		runTest {
			val player = player(PlayerConfig(defaultSubtitleLanguage = "nl"), subtitles("nl"))
			player.queue(listOf(TestItem("one"), TestItem("two")))
			player.play()
			runCurrent()
			assertEquals("nl", player.subtitle()?.language)
			player.subtitle(null)
			player.next()
			runCurrent()
			assertNull(player.subtitle())
		}

	@Test
	fun theNextTitleStartsInTheChosenLanguageEvenWhenTheTracksMove() =
		runTest {
			val languages = mutableListOf<String?>()
			val backend =
				object : FakeVideoBackend() {
					override suspend fun load(
						url: String,
						opts: LoadOptions,
					) {
						languages += opts.preferredAudioLanguage
						chosenAudio = null
						super.load(url, opts)
					}
				}
			backend.audio = audio("en", "nl")
			val subject = NMVideoPlayer(backend, backend, backgroundScope)
			subject.queue(listOf(TestItem("first"), TestItem("gap"), TestItem("second")))
			subject.setup(PlayerConfig())
			subject.play()
			runCurrent()
			subject.audioTrack(backend.audio[1])
			backend.audio = audio("en")
			subject.next()
			runCurrent()
			backend.audio = audio("en", "fr", "nl")
			subject.next()
			runCurrent()

			assertEquals(listOf(null, "nl", "nl"), languages)
			assertEquals("nl", subject.audioTrack()?.language)
		}

	@Test
	fun theAudioTrackIsChosenTheSameWay() =
		runTest {
			val subject = player(PlayerConfig(defaultAudioLanguage = "en"), audioTracks = audio("nl", "en-US"))

			assertEquals("en-US", subject.audioTrack()?.language)
		}

	@Test
	fun aHostWithNoOpinionGetsTheEnginesOwnPick() =
		runTest {
			val subject = player(PlayerConfig(), subtitles("en", "nl"))

			assertNull(subject.subtitle())
		}

	// ── Segment windows ──────────────────────────────────────────────────────

	@Test
	fun segmentOptionsSeekInSecondsAndHoldAtTheRequestedEnd() =
		runTest {
			val (subject, backend) = playing()
			val window = SegmentOptions(startSec = 2.5, endSec = 5.0)
			assertEquals(SegmentEndBehaviour.Advance, window.onEnd)
			val boundaries = mutableListOf<SegmentBoundary>()
			subject.on(VideoEvents.SegmentBoundary) { boundaries += it }
			subject.playSegment(window.copy(onEnd = SegmentEndBehaviour.Hold))
			assertEquals(2.5, subject.time())
			backend.tick(4.9)
			runCurrent()
			assertEquals(PlayState.PLAYING, subject.playState())
			backend.tick(5.0)
			runCurrent()
			val boundary = boundaries.single()
			assertEquals(window.startSec, boundary.startSec)
			assertEquals(window.endSec, boundary.endSec)
			assertEquals(boundary.startTime, boundary.startSec)
			assertEquals(boundary.endTime, boundary.endSec)
			assertEquals(SegmentEndBehaviour.Hold, boundary.onEnd)
			assertEquals(PlayState.PAUSED, subject.playState())
			subject.dispose()
		}

	private fun TestScope.playing(): Pair<NMVideoPlayer, FakeVideoBackend> {
		val backend = FakeVideoBackend()
		val subject = NMVideoPlayer(backend, backend, backgroundScope)
		backgroundScope.launch {
			subject.setup(PlayerConfig())
			subject.play()
		}
		runCurrent()
		return subject to backend
	}

	@Test
	fun aQueuedLoopCannotSeekTheNextTitle() =
		runTest {
			val (subject, backend) = playing()
			subject.queue(listOf(TestItem("one"), TestItem("two")))
			subject.playSegment(SegmentBoundary("intro", "intro", 10.0, 20.0), SegmentEndBehaviour.Loop)
			backend.tick(21.0)
			subject.next()
			backend.tick(22.0)
			runCurrent()
			assertEquals(22.0, subject.time())
		}

	@Test
	fun aLoopingWindowSeeksBackRatherThanRunningOn() =
		runTest {
			val (subject, backend) = playing()
			subject.playSegment(SegmentBoundary("intro", "intro", 10.0, 20.0), SegmentEndBehaviour.Loop)
			runCurrent()

			backend.tick(21.0)
			runCurrent()

			assertEquals(10.0, subject.time(), "onEnd was ignored, so every window behaved as Advance")
		}

	@Test
	fun aLoopingWindowStaysOpen() =
		runTest {
			val (subject, backend) = playing()
			subject.playSegment(SegmentBoundary("intro", "intro", 10.0, 20.0), SegmentEndBehaviour.Loop)
			runCurrent()
			var boundaries = 0
			subject.on(VideoEvents.SegmentBoundary) { boundaries += 1 }

			backend.tick(21.0)
			backend.tick(22.0)
			runCurrent()
			backend.tick(21.0)
			runCurrent()

			assertEquals(2, boundaries)
		}

	@Test
	fun aHoldingWindowPausesOnTheLastFrame() =
		runTest {
			val (subject, backend) = playing()
			subject.playSegment(SegmentBoundary("intro", "intro", 10.0, 20.0), SegmentEndBehaviour.Hold)
			runCurrent()

			backend.tick(21.0)
			runCurrent()

			assertEquals(PlayState.PAUSED, subject.playState())
		}

	@Test
	fun advanceSaysSoAndLetsPlaybackCarryOn() =
		runTest {
			val (subject, backend) = playing()
			val segment = SegmentBoundary("credits", "credits", 10.0, 20.0)
			subject.playSegment(segment, SegmentEndBehaviour.Advance)
			runCurrent()
			val boundaries = mutableListOf<SegmentBoundary>()
			subject.on(VideoEvents.SegmentBoundary) { boundaries += it }

			backend.tick(21.0)
			backend.tick(21.5)
			runCurrent()
			backend.tick(22.0)
			runCurrent()

			assertEquals(PlayState.PLAYING, subject.playState())
			assertEquals(listOf(segment), boundaries, "a closed window must not keep firing")
		}
}
