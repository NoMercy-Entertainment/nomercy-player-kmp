// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class SourceSelectionTest {
	private val first = TestItem("first", "https://example.com/first.m3u8")
	private val second = TestItem("second", "https://example.com/second.m3u8")

	private suspend fun TestScope.queued(backend: FakeVideoBackend): NMVideoPlayer {
		val player = NMVideoPlayer(backend, backend, backgroundScope)
		backend.audio = listOf("en", "nl").map { AudioTrack(id = it, language = it, label = it) }
		backend.subtitleTracks = listOf("en", "de").map { SubtitleTrack(id = it, language = it, label = it) }
		player.queue(listOf(first, second))
		player.setup(PlayerConfig(defaultAudioLanguage = "nl", defaultSubtitleLanguage = "de"))
		return player
	}

	// sound-queue/lang-not-selected-before-play
	@Test
	fun theFirstLoadRequestsThePreferredLanguageBeforeSoundStarts() =
		runTest {
			val languages = mutableListOf<String?>()
			val engine =
				object : FakeVideoBackend() {
					override suspend fun load(
						url: String,
						opts: LoadOptions,
					) {
						languages += opts.preferredAudioLanguage
						super.load(url, opts)
					}
				}
			val player = queued(engine)
			player.play()
			testScheduler.runCurrent()

			assertEquals(listOf<String?>("nl"), languages)
			assertEquals("nl", engine.audioTrack()?.language)
		}

	// system-setup/language-preference-used
	@Test
	fun theFirstPlaybackUsesBothPreferredLanguages() =
		runTest {
			val player = queued(FakeVideoBackend())
			val heard = mutableListOf<Pair<String?, String?>>()
			player.on(CoreEvents.Playing) { heard += player.audioTrack()?.language to player.subtitle()?.language }

			player.play()
			testScheduler.runCurrent()

			assertEquals("nl" to "de", heard.single())
		}

	// picture/quality-low-not-explained
	@Test
	fun aHighQualityPickSurvivesAReorderedLadderOnTheNextEpisode() =
		runTest {
			val backend =
				object : FakeVideoBackend() {
					override fun bandwidthEstimate(): Int = 20_000_000
				}
			val low = QualityLevel(480, 1_000_000, "avc1")
			val high = QualityLevel(1080, 5_000_000, "avc1")
			backend.levels = listOf(low, high)
			val player = queued(backend)
			player.play()
			testScheduler.runCurrent()
			player.quality(1)
			val nextHigh = high.copy(bitrate = 6_000_000)
			backend.quality(null)
			backend.levels = listOf(nextHigh, low)

			player.next()
			testScheduler.runCurrent()

			assertEquals(nextHigh, player.quality())
		}
}
