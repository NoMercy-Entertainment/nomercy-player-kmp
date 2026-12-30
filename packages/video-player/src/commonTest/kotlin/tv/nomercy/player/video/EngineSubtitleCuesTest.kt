// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleCue
import tv.nomercy.player.core.events.SubtitleCueChange
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.subtitles.CaptionPlayback
import tv.nomercy.player.video.subtitles.SubtitleOverlayPlugin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The engine's own cues, reaching the player.
//
// Media3 has reported these through Player.Listener.onCues all along and
// AVFoundation through its legible output; neither was subscribed to, and there
// was no canonical name for the event even if they had been. So a viewer who
// selected a track the container already carried watched a film with the track
// decoding and no words on screen.
//
// Driven through the backend's own channel rather than by emitting the player
// event directly. Emitting CoreEvents.SubtitleCue here would test the renderer
// again and leave the forwarding — the part that was missing — unexercised.
class EngineSubtitleCuesTest {
	@Test
	fun theEnginesCuesReachThePlayersChannel() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend)
			player.setup()

			val seen: MutableList<SubtitleCueChange> = mutableListOf()
			player.on(CoreEvents.SubtitleCue) { seen += it }

			backend.fire(
				CanonicalBackendEvent.SUBTITLE_CUE,
				SubtitleCueChange(listOf(SubtitleCue(text = LINE, plainText = LINE)), language = "nl"),
			)

			assertEquals(listOf(LINE), seen.single().cues.map { it.text })
			assertEquals("nl", seen.single().language)
		}

	// subtitles/empty-report
	@Test
	fun anEmptyReportClearsThePicture() =
		runTest {
			// Both engines report an empty group when a cue ends and when the track
			// is deselected. Dropped as "no news", the last line of dialogue stays
			// on the picture until the next one replaces it.
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend)
			player.setup()

			val seen: MutableList<SubtitleCueChange> = mutableListOf()
			player.on(CoreEvents.SubtitleCue) { seen += it }

			val overlay = SubtitleOverlayPlugin()
			player.addPlugin(overlay)
			backend.fire(CanonicalBackendEvent.SUBTITLE_CUE, SubtitleCueChange(listOf(row(LINE, 10.0))))
			assertEquals(listOf(LINE), overlay.boxes.value.map { it.text })
			seen.clear()
			backend.fire(CanonicalBackendEvent.SUBTITLE_CUE, SubtitleCueChange())

			assertTrue(seen.single().cues.isEmpty())
			assertTrue(overlay.boxes.value.isEmpty())
		}

	// subtitles/no-duplicates, subtitles/repeated-cue
	@Test
	fun repeatingAnEmbeddedCueReportLeavesOneVisibleLine() =
		runTest {
			val playback = CaptionPlayback(this)
			playback.start()
			val report = SubtitleCueChange(listOf(row(LINE, 10.0)))
			repeat(2) {
				playback.backend.fire(CanonicalBackendEvent.SUBTITLE_CUE, report.copy())
				assertEquals(listOf(LINE), playback.lines)
			}
		}

	// subtitles/repeated-segment
	@Test
	fun replacingAnActiveLineUpdatesItsTextWithoutAChangeEvent() =
		runTest {
			val playback = CaptionPlayback(this)
			playback.start()
			for (line in listOf(LINE, "The tide turned.")) {
				playback.overlay.show(listOf(row(line, 10.0)))
				assertEquals(listOf(line), playback.lines)
			}
		}

	// subtitles/bad-embedded
	@Test
	fun malformedEmbeddedDataIsIgnoredWhilePlaybackAdvances() =
		runTest {
			// A fabricated empty change would tell a renderer to clear the picture
			// on an engine that never had anything to say.
			val playback = CaptionPlayback(this)
			playback.start()
			val player = playback.player
			playback.at(1.0)
			val seen: MutableList<SubtitleCueChange> = mutableListOf()
			player.on(CoreEvents.SubtitleCue) { seen += it }

			playback.backend.fire(CanonicalBackendEvent.SUBTITLE_CUE, "not a cue change")
			playback.at(2.0)

			assertTrue(seen.isEmpty())
			assertEquals(2.0, player.time())
			assertEquals(PlayState.PLAYING, player.playState())
		}

	@Test
	fun closedCaptionRowsAreOneBlockAtTheBottomCentre() =
		runTest {
			val shown = cuesShownFor("cea-608", listOf(row("third", 14.29), row("first", 0.0), row("second", 7.14)))

			val block = shown.single()
			assertEquals("first\nsecond\nthird", block.text)
			assertEquals("first\nsecond\nthird", block.plainText)
			assertEquals(null, block.line)
			assertEquals(null, block.position)
			assertEquals("center", block.align)
			assertEquals(100.0, block.size)
		}

	@Test
	fun aSubtitleKeepsItsOwnPlace() =
		runTest {
			val rows = listOf(row("top", 10.0), row("bottom", 90.0))

			assertEquals(rows, cuesShownFor("vtt", rows))
		}

	@Test
	fun noCaptionRowMeansNoBlock() =
		runTest {
			assertEquals(emptyList(), cuesShownFor("cea-708", emptyList()))
		}

	private suspend fun cuesShownFor(
		format: String,
		rows: List<SubtitleCue>,
	): List<SubtitleCue> {
		val backend = FakeVideoBackend()
		val player = NMVideoPlayer(backend, backend)
		player.setup()
		backend.subtitleTrack(SubtitleTrack(id = "text:0", language = "en", label = "CC", format = format))

		val seen: MutableList<SubtitleCueChange> = mutableListOf()
		player.on(CoreEvents.SubtitleCue) { seen += it }
		backend.fire(CanonicalBackendEvent.SUBTITLE_CUE, SubtitleCueChange(rows))

		return seen.single().cues
	}

	private fun row(
		text: String,
		line: Double,
	): SubtitleCue = SubtitleCue(text = text, plainText = text, line = line, align = "start", position = 20.0)

	private companion object {
		const val LINE = "Wat is er met je hand gebeurd?"
	}
}
