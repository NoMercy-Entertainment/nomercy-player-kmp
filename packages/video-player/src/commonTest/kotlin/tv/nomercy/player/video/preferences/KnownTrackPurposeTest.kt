// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

internal class KnownTrackPurposeTest : VideoPreferencesScene() {
	// access-and-input/caption-purpose
	@Test
	fun aSavedCaptionChoiceWinsOverOrdinarySubtitlesInTheSameLanguage() =
		runTest {
			val rig = rig()
			val englishSdh = english.copy(id = "captions", label = "English (SDH)")
			try {
				rig.backend.subtitleTracks = listOf(english, englishSdh)
				rig.player.subtitle(englishSdh)
				rig.plugin.awaitWrites()
				val captions = englishSdh.copy(id = "next-sdh")
				rig.backend.subtitleTracks = listOf(english, captions)
				rig.backend.chosenSubtitle = english
				rig.plugin.restore()
				assertEquals(captions, rig.player.subtitle())
			} finally {
				rig.player.dispose()
			}
		}

	// access-and-input/audio-description
	@Test
	fun aSavedDescribedTrackWinsOverOrdinaryAudioInTheSameLanguage() =
		runTest {
			val rig = rig()
			try {
				val described = audioEnglish.copy(id = "described", label = "English (Audio Description)")
				rig.backend.audio = listOf(audioEnglish, described)
				rig.player.audioTrack(described)
				rig.plugin.awaitWrites()
				val narration = described.copy(id = "next-description")
				rig.backend.audio = listOf(audioEnglish, narration)
				rig.backend.chosenAudio = audioEnglish
				rig.plugin.restore()
				assertEquals(narration, rig.player.audioTrack())
			} finally {
				rig.player.dispose()
			}
		}
}
