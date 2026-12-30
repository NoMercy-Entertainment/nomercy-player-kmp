// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.subtitles

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeFetcher
import tv.nomercy.player.testing.FakeStorage
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.SegmentBoundary
import tv.nomercy.player.video.SegmentEndBehaviour
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals

internal const val WAIT = "Wait."
internal const val GO = "Go."
internal const val DIALOGUE = "WEBVTT\n\n00:01.000 --> 00:03.000\n$WAIT\n\n00:02.000 --> 00:04.000\n$GO"
internal val captions = SubtitleTrack("dialogue", "en", "Dialogue", url = "https://example.com/en.vtt")

private object Film : VideoPlaylistItem {
	override val id = "harbor"
	override val title = "Harbor"
	override val url = "https://example.com/film.m3u8"
	override val durationSeconds = 3600.0
	override val progress: WatchProgress? = null
	override val subtitles = listOf(captions, SubtitleTrack("other", "nl", "Dutch", url = "https://example.com/nl.vtt"))
}

internal class CaptionPlayback(
	private val scope: TestScope,
	fetcher: Fetcher = FakeFetcher().respondWith(body = DIALOGUE),
) {
	val streams = mutableListOf<String>()
	val backend: FakeVideoBackend =
		object : FakeVideoBackend() {
			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				streams += url
				super.load(url, opts)
			}
		}
	val player = NMVideoPlayer(backend, backend, scope = scope.backgroundScope, fetcher = fetcher, storage = FakeStorage())
	val overlay = SubtitleOverlayPlugin()
	val lines get() = overlay.boxes.value.map { it.text }

	suspend fun start() {
		player.setup()
		player.addPlugin(overlay)
		player.queue(listOf(Film))
		player.play()
		drain()
		assertEquals(PlayState.PLAYING, player.playState())
	}

	suspend fun select(track: SubtitleTrack? = captions) {
		player.subtitle(track)
		drain()
	}

	fun at(seconds: Double): List<String> {
		backend.tick(seconds)
		drain()
		return lines
	}

	fun drain() {
		scope.testScheduler.runCurrent()
	}
}

class KnownSubtitlePlaybackTest {
	@Test
	fun theSameTrackerAnnouncesEntryAndExitWithTheOriginalWindow() =
		runTest {
			val playback = playFile()
			val trackers = mutableSetOf<String>()
			val edges = mutableListOf<Double>()
			playback.player.on(CoreEvents.CueEnter) {
				trackers += requireNotNull(it.trackerId)
				edges += it.cue.start
			}
			playback.player.on(CoreEvents.CueExit) {
				trackers += requireNotNull(it.trackerId)
				edges += it.cue.end
			}
			playback.at(1.5)
			playback.at(2.5)
			playback.at(3.5)
			playback.at(4.5)
			assertEquals(1, trackers.size)
			assertEquals(listOf(1.0, 2.0, 3.0, 4.0), edges)
		}

	private suspend fun TestScope.playFile(body: String = DIALOGUE): CaptionPlayback {
		val playback = CaptionPlayback(this, FakeFetcher().respondWith(body = body))
		playback.start()
		playback.select()
		return playback
	}

	// subtitles/overlap
	@Test
	fun bothLinesStayVisibleUntilEachReachesItsOwnEnd() =
		runTest {
			val playback = playFile()
			assertEquals(listOf(WAIT), playback.at(1.0))
			assertEquals(listOf(WAIT, GO), playback.at(2.0))
			assertEquals(listOf(GO), playback.at(3.0))
			assertEquals(emptyList(), playback.at(4.0))
		}

	// subtitles/bad-time
	@Test
	fun aBackwardCueNeverAppearsBesideValidDialogue() =
		runTest {
			val playback = playFile("$DIALOGUE\n\n00:03.000 --> 00:01.000\nWrong")
			assertEquals(listOf(WAIT), playback.at(1.0))
			assertEquals(listOf(WAIT, GO), playback.at(2.5))
			assertEquals(listOf(GO), playback.at(3.0))
		}

	// subtitles/last-exit
	@Test
	fun theFinalCaptionIsGoneWhenTheEndListenerRuns() =
		runTest {
			val playback = playFile("WEBVTT\n\n00:59:58.000 --> 01:00:00.000\n$GO")
			val atEnd = mutableListOf<List<String>>()
			playback.player.on(CoreEvents.Ended) { atEnd += playback.lines }
			assertEquals(listOf(GO), playback.at(3599.5))
			playback.backend.fire(CanonicalBackendEvent.ENDED)
			playback.drain()
			assertEquals(listOf(emptyList<String>()), atEnd)
		}

	// subtitles/clipping
	@Test
	fun holdingAClipAtItsEndHidesTheNextScenesLine() =
		runTest {
			val playback = playFile("WEBVTT\n\n00:01.000 --> 00:02.000\n$WAIT\n\n00:02.000 --> 00:04.000\n$GO")
			playback.player.playSegment(SegmentBoundary("dock", "scene", 1.0, 2.0), SegmentEndBehaviour.Hold)
			assertEquals(listOf(WAIT), playback.at(1.5))
			val held = playback.at(2.1)
			assertEquals(PlayState.PAUSED, playback.player.playState())
			assertEquals(emptyList(), held)
		}

	// subtitles/skipped-cue
	@Test
	fun aShortMessageCrossedBetweenTicksFiresOnlyDuringPlayback() =
		runTest {
			val playback = playFile()
			val messages = mutableListOf<String>()
			playback.player.on(CoreEvents.CueEnter) { messages += requireNotNull(it.text) }
			playback.at(0.5)
			playback.at(3.5)
			val played = messages.toList()
			messages.clear()
			playback.player.time(0.5)
			playback.at(0.5)
			playback.player.time(3.5)
			playback.at(3.5)
			assertEquals(listOf(WAIT, GO) to listOf(GO), played to messages)
		}

	// subtitles/forced-follow
	@Test
	fun forcedSignsFollowAudioInAutomaticMode() =
		runTest {
			assertEquals(listOf(signs, null), switchAudio(manualOff = false))
		}

	@Test
	fun manualOffKeepsForcedSignsOffWhenAudioChanges() =
		runTest {
			assertEquals(listOf(null, null), switchAudio(manualOff = true))
		}

	@Test
	fun signsMatchTheOpeningSoundTrackBeforeAnySwitch() =
		runTest {
			val playback = CaptionPlayback(this)
			playback.backend.audio = listOf(french)
			playback.backend.subtitleTracks = listOf(signs)
			playback.start()
			assertEquals(signs, playback.player.subtitle())
		}

	private val signs = SubtitleTrack("signs", "fr", "Forced", forced = true)
	private val french = AudioTrack("dub", "fr", "French")

	private suspend fun TestScope.switchAudio(manualOff: Boolean): List<SubtitleTrack?> {
		val playback = CaptionPlayback(this)
		val original = AudioTrack("original", "ja", "Original")
		playback.backend.subtitleTracks = listOf(signs)
		playback.backend.audio = listOf(original, french)
		playback.start()
		if (manualOff) playback.select(null)
		return listOf(french, original).map { track ->
			playback.player.audioTrack(track)
			playback.drain()
			assertEquals(track, playback.player.audioTrack())
			playback.player.subtitle()
		}
	}
}
