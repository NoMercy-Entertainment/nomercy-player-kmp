// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.player

import tv.nomercy.player.core.chapters.ChapterController
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.cues.SpriteCue
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.dsp.EqBand
import tv.nomercy.player.core.dsp.EqPreset
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.TimeState
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.plugins.audio.MixerOptions
import kotlin.test.Test
import kotlin.test.assertEquals

class PublicNamesTest {
	@Test
	fun playerIdentityReadsBackTheConstructionId() {
		val player = ComposedPlayer(playerId = "preview")
		assertEquals("preview", player.id)
		assertEquals(player.playerId, player.id)
	}

	@Test
	fun onceAndOffUseTheSameListenersAsOn() {
		val player = ComposedPlayer()
		val event = EventKey<Int>("test:count")
		val original = player.listenerCount()
		val heard = mutableListOf<Int>()
		val listener: (Int) -> Unit = { heard += it }

		player.on(event, listener)
		player.once(event) { heard += it * 2 }
		assertEquals(2, player.listenersOf(event.name).size)
		assertEquals(original + 2, player.listenerCount())
		player.emit(event, 3)
		player.off(event, listener)
		player.emit(event, 4)
		assertEquals(listOf(3, 6), heard)
		assertEquals(false, player.hasListeners(event.name))
		assertEquals(original, player.listenerCount())
	}

	@Test
	fun timeReportsSecondsUnderBothNames() {
		val state = TimeState(1.25, 5.0, 3.0, 3.75, 25.0)
		assertEquals(1.25, state.position)
		assertEquals(state.time, state.position)
	}

	@Test
	fun interlacingPreservesAnUnknownAnswer() {
		val facts = VideoFacts(VideoCodec.H264, 720, 576, isInterlaced = true)
		assertEquals(true, facts.interlaced)
		assertEquals(facts, VideoFacts(codec = VideoCodec.H264, width = 720, height = 576, interlaced = true))
		assertEquals(null, facts.copy(isInterlaced = null).interlaced)
	}

	@Test
	fun transportReasonsHaveStableIds() {
		assertEquals("backend-refused", PreventedReason.BACKEND_REFUSED.id)
		assertEquals("nothing-loaded", PreventedReason.NOTHING_LOADED.id)
	}

	@Test
	fun outputLossUsesTheSamePolicyInBothDirections() {
		assertEquals("pause", PlayerConfig(pauseOnOutputLoss = true).audioOutputLoss.token)
		assertEquals(false, PlayerConfig(audioOutputLoss = AudioOutputLoss.DEFAULT).pauseOnOutputLoss)
		assertEquals(true, PlayerConfig(audioOutputLoss = AudioOutputLoss.PAUSE).pauseOnOutputLoss)
	}

	@Test
	fun chapterBoundsFollowTheSortedTimelineInSeconds() {
		val chapter = Chapter(index = 1, start = 4.25, end = 8.5, title = "Part")
		assertEquals(1, chapter.index)
		assertEquals(8.5, chapter.end)
		val controller = ChapterController()
		controller.ingest(listOf(Chapter(start = 4.25, title = "Part"), Chapter(startTime = 0.0, title = "Intro")))
		controller.durationChanged(8.5)
		val chapters = controller.chapters()
		assertEquals(4.25, chapters.first().end)
		assertEquals(1, chapters.last().index)
		assertEquals(4.25, chapters.last().start)
		assertEquals(chapters.last().startTime, chapters.last().start)
		assertEquals(8.5, chapters.last().end)
	}

	@Test
	fun spriteDimensionsArePixels() {
		val cue = SpriteCue(start = 0.0, end = 2.0, url = "tile.jpg", x = 0, y = 0, w = 160, h = 90)
		assertEquals(160, cue.width)
		assertEquals(90, cue.height)
		assertEquals(160, cue.w)
		assertEquals(90, cue.h)
	}

	@Test
	fun presetCarriesTheBandGainInDecibels() {
		val band = EqBand(frequency = 320, gain = -2.5, qualityFactor = 1.25)
		val preset = EqPreset(name = "Voice", values = listOf(band))
		assertEquals(-2.5, preset.values.single().gain)
		assertEquals(-2.5, preset.bands.single().gainDb)
		assertEquals(1.25, band.qualityFactor)
		assertEquals("peaking", band.type)
	}

	@Test
	fun mixerGainIsInDecibels() {
		assertEquals(-4.5, MixerOptions(gain = -4.5).gainDb)
		assertEquals(-4.5, MixerOptions(gainDb = -4.5).gain)
	}

	@Test
	fun sampleRateIsInHertz() {
		val stereo = SoundFacts(SoundCodec.AAC, 2)
		assertEquals(2, stereo.channels)
		assertEquals(null, stereo.sampleRate)
		assertEquals(48_000, SoundFacts(codec = SoundCodec.AAC, sampleRate = 48_000).sampleRateHz)
		assertEquals(44_100, SoundFacts(SoundCodec.AAC, sampleRateHz = 44_100).sampleRate)
	}
}
