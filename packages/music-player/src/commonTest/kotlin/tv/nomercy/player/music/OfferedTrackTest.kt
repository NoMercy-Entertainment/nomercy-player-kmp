// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import kotlin.test.Test
import kotlin.test.assertEquals

private data class OfferedTrack(
	override val offer: SourceOffer,
	override val id: String = "track",
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

/** The music player with a track that has several files, on a device that answers nothing. */
class OfferedTrackTest {
	private val lossless = version("flac", SoundCodec.FLAC, SourceContainer.FLAC, bitrate = 900_000)
	private val small = version("mp3", SoundCodec.MP3, SourceContainer.MP3, bitrate = 320_000)

	private fun version(
		id: String,
		codec: SoundCodec,
		container: SourceContainer,
		bitrate: Int,
	) = SourceVersion(
		id,
		"https://example.com/$id",
		container,
		bitrate,
		sound = listOf(SoundFacts(codec, channels = 2, sampleRateHz = 44_100)),
	)

	@Test
	fun theBestFilePlaysAndTheOtherOneFollowsWhenItFails() =
		runTest {
			val told: MutableList<String> = mutableListOf()
			val backend = SilentBackend()
			val player = NMMusicPlayer(backend, scope = backgroundScope)
			player.on(SourceEvents.Chosen) { told += "chosen ${it.id}" }
			player.on(SourceEvents.Switched) { told += "switched ${it.from} to ${it.to}" }
			player.setup()
			player.ready().await()
			player.queue(listOf(OfferedTrack(SourceOffer("offer-1", listOf(small, lossless), emptyList()))))
			player.play()
			assertEquals(listOf(lossless.url), backend.loadedUrls)

			backend.currentTime(42.0)
			val failure = EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, ReasonCode.MEASURED_DECODE_ERROR)
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			runCurrent()

			assertEquals(listOf(lossless.url, small.url), backend.loadedUrls)
			assertEquals(listOf("chosen flac", "switched flac to mp3"), told)
			assertEquals(2, backend.playCount)
		}

	private val first = OfferedTrack(SourceOffer("offer-1", listOf(small), emptyList()), id = "first")
	private val second = OfferedTrack(SourceOffer("offer-2", listOf(small, lossless), emptyList()), id = "second")

	private suspend fun TestScope.playingFirst(backend: TwoTrackBackend): NMMusicPlayer {
		val player = NMMusicPlayer(backend, transitions = backend, scope = backgroundScope)
		player.setup()
		player.ready().await()
		player.queue(listOf(first, second))
		player.play()
		return player
	}

	@Test
	fun aTrackWithOnlyAnOfferWaitsInTheSecondSlot() =
		runTest {
			val backend = TwoTrackBackend()
			playingFirst(backend).prepareNext(second)

			assertEquals(listOf("loadSecondary:${lossless.url}"), backend.calls)
		}

	@Test
	fun aTrackThatWasFadedInGoesOnInItsOwnNextFile() =
		runTest {
			val told: MutableList<String> = mutableListOf()
			val backend = TwoTrackBackend()
			val player = playingFirst(backend)
			player.on(SourceEvents.Chosen) { told += "chosen ${it.id}" }
			player.on(SourceEvents.Switched) { told += "switched ${it.from} to ${it.to}" }
			player.crossfadeTo(second, 2.0)
			player.adoptCrossfaded(second)
			val failure = EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, ReasonCode.MEASURED_DECODE_ERROR)
			backend.fire(CanonicalBackendEvent.ERROR, failure)
			runCurrent()

			assertEquals("loadSecondary:${lossless.url}", backend.calls.first())
			assertEquals(listOf("chosen flac", "switched flac to mp3"), told)
		}
}
