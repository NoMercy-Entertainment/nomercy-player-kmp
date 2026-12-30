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
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.QualityMode
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

// The web picks a track by its position in the list. Both forms answer alike here.
class TrackIndexFormsTest {
	@Test
	fun playableIndicesPickTheSameLevelsAfterFiltering() {
		val rig = Rig()
		val first = rig.backend.levels.first()
		rig.backend.levels = listOf(first.copy(supported = false), rig.backend.levels.last())

		assertEquals(listOf(0), rig.player.qualityLevels().map { it.index })
		assertEquals(listOf(0, 1), rig.player.qualityLevels(includeUnsupported = true).map { it.index })
	}

	@Test
	fun manifestDefaultIsIndependentOfAudioSelection() {
		val track = AudioTrack("audio:0", "nl", "Dutch")
		assertEquals(null, track.default)
		assertEquals(false, track.withDefault(false).default)
	}

	@Test
	fun forcedSidecarReportsItsOwnExtensionAndManifestDefault() {
		val track = SubtitleTrack("sub:1", "en", "English", forced = true, url = "captions.SRT?part=1")
		assertEquals("srt", track.ext)
		assertEquals("forced", track.type)
		assertEquals(true, track.withDefault(true).default)
		assertEquals(null, track.copy(url = null).ext)
	}

	private class Rig {
		val backend =
			FakeVideoBackend().apply {
				audio = listOf(AudioTrack("a", "en", "A"), AudioTrack("b", "nl", "B"))
				subtitleTracks = listOf(SubtitleTrack("s", "en", "S"), SubtitleTrack("t", "nl", "T"))
				levels = listOf(QualityLevel(1080, 6_000_000, "avc1"), QualityLevel(720, 3_000_000, "avc1"))
			}
		val player = ComposedPlayer(backend = backend, video = backend)
		val heard = mutableListOf<Any?>()

		init {
			player.on(CoreEvents.BeforeAudioTrack) { heard += it.data.id }
			player.on(CoreEvents.AudioTrack) { heard += it }
			player.on(CoreEvents.BeforeSubtitle) { heard += it.data.track }
			player.on(CoreEvents.Subtitle) { heard += it }
			player.on(CoreEvents.QualityState) { heard += it }
		}
	}

	@Test
	fun anAudioTrackPickedByPositionIsThePickByObject() =
		runTest {
			val byObject = Rig()
			val byIndex = Rig()

			byObject.player.audioTrack(byObject.backend.audio[1])
			byIndex.player.audioTrack(1)

			assertEquals(byObject.heard, byIndex.heard)
			assertEquals("b", byIndex.player.audioTrack()?.id)
		}

	// subtitles/selection-event
	@Test
	fun pickingASubtitleByPositionOrObjectAnnouncesItsIndex() =
		runTest {
			val byObject = Rig()
			val byIndex = Rig()

			byObject.player.subtitle(byObject.backend.subtitleTracks[1])
			byIndex.player.subtitle(1)

			assertEquals(listOf(SubtitlePayload(1.0)), byIndex.heard.filterIsInstance<SubtitlePayload>())
			assertEquals(byObject.heard, byIndex.heard)
			assertEquals("t", byIndex.player.subtitle()?.id)
		}

	@Test
	fun aSubtitlePositionOutsideTheListIsToldAndShowsNothing() =
		runTest {
			val rig = Rig()
			rig.player.subtitle(0)
			rig.heard.clear()

			rig.player.subtitle(9)

			assertEquals(listOf<Any?>(9.0, SubtitlePayload(9.0)), rig.heard)
			assertEquals(null, rig.player.subtitle())
		}

	@Test
	fun aQualityPickedByPositionPinsThatLevel() =
		runTest {
			val rig = Rig()

			rig.player.quality(1)

			assertEquals(rig.backend.levels[1], rig.player.quality())
			assertEquals(QualityMode.MANUAL, rig.player.qualityMode())
		}

	@Test
	fun aQualityPositionOutsideTheListIsAChoiceThatPinsNothing() =
		runTest {
			val rig = Rig()

			rig.player.quality(9)

			assertEquals(null, rig.player.quality())
			assertEquals(QualityMode.MANUAL, rig.player.qualityMode())
		}
}
