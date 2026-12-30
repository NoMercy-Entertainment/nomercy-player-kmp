// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

private const val MASTER_URL = "https://example.com/film.m3u8"

class KnownRenditionChoicesTest {
	private val english = SoundFacts(SoundCodec.AAC, channels = 2, language = "eng")
	private val dutch = english.copy(language = "nld")
	private val low = QualityLevel(360, 500_000, "avc1")
	private val high = QualityLevel(720, 2_500_000, "avc1")
	private val engine = ListeningEngine(mutableListOf())

	private fun version(
		level: QualityLevel,
		tracks: List<SoundFacts>,
	) = SourceVersion(
		"v:${level.height}",
		MASTER_URL,
		SourceContainer.HLS_FMP4,
		bitrate = level.bitrate,
		video = VideoFacts(VideoCodec.H264, level.height * 16 / 9, level.height),
		sound = tracks,
		variantUri = "${level.height}.m3u8",
	)

	private suspend fun TestScope.play(): ComposedPlayer {
		val versions = listOf(version(high, listOf(english, dutch)), version(low, listOf(english)))
		val item = OfferedItem("film", SourceOffer("choices", versions, emptyList()))
		engine.levels = listOf(low, high)
		engine.audio = listOf(AudioTrack("1", "eng", "English"), AudioTrack("2", "nld", "Dutch"))
		val player = ComposedPlayer(engine, video = engine, scope = backgroundScope, storage = InMemoryStorage())
		player.setup()
		player.load(item, LoadOptions(autoplay = true))
		testScheduler.runCurrent()
		val (_, options) = engine.loads.single()
		assertEquals(versions, options.sources)
		return player
	}

	// tracks/paired-quality
	@Test
	fun choosingAudioAvailableOnlyInTheLargerVariantSwitchesThePicture() =
		runTest {
			val player = play()
			player.quality(low)
			assertEquals(low, engine.quality())
			player.audioTrack(1)
			testScheduler.runCurrent()
			assertEquals("nld", player.audioTrack()?.language)
			assertEquals(high, engine.quality())
		}

	// quality/append-fallback
	@OptIn(ExperimentalCoroutinesApi::class)
	@Test
	fun repeatedPiecesWithoutPlayableProgressMoveToTheSmallerVariant() =
		runTest {
			val player = play()
			val warnings = mutableListOf<String>()
			player.on(CoreEvents.Warning) { warnings += it.code }
			player.play()
			engine.quality(high)
			engine.tick(12.0)
			engine.heldUntil = 24.0
			engine.fire(CanonicalBackendEvent.WAITING)
			testScheduler.runCurrent()
			repeat(player.options().recoveryLimits.silentPieceSeconds + 1) { index ->
				engine.heldUntil = 24.0 + (index + 1) * 2.0
				testScheduler.advanceTimeBy(1_000L)
				testScheduler.runCurrent()
			}
			assertContains(warnings, "core:media/stalled")
			val attempts = engine.loads.map { load -> load.second.sources.map { it.id } }
			assertEquals(listOf(listOf("v:720", "v:360"), listOf("v:360")), attempts)
			val (_, resumed) = engine.loads.last()
			assertEquals(12_000L, resumed.startPositionMs)
		}
}
