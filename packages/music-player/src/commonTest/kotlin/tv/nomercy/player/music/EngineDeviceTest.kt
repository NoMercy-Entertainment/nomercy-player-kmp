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
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.MediaBackend
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.testing.FakeDeviceHost
import kotlin.test.Test
import kotlin.test.assertEquals

private data class AskedTrack(
	override val offer: SourceOffer,
	override val id: String = "asked",
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

/** A player built as an app builds it: no platform, so the engine says which device this is. */
class EngineDeviceTest {
	private val lossless = version("flac", SoundCodec.FLAC, SourceContainer.FLAC, bitrate = 900_000)
	private val small = version("mp3", SoundCodec.MP3, SourceContainer.MP3, bitrate = 320_000)
	private val track = AskedTrack(SourceOffer("offer-1", listOf(lossless, small), emptyList()))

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

	private class DeviceEngine(
		override val deviceHost: DeviceHost,
		val engine: SilentBackend = SilentBackend(),
	) : MediaBackend by engine

	private suspend fun TestScope.playing(
		backend: MediaBackend,
		storage: Storage,
		item: AskedTrack = track,
	): NMMusicPlayer {
		val player = NMMusicPlayer(backend, scope = backgroundScope, storage = storage)
		player.setup()
		player.ready().await()
		player.queue(listOf(item))
		player.play()
		runCurrent()
		return player
	}

	@Test
	fun theEnginesDeviceRefusesWhatItCannotPlay() =
		runTest {
			val backend = DeviceEngine(FakeDeviceHost(missingSound = setOf(SoundCodec.FLAC)))

			val player = playing(backend, InMemoryStorage())

			// A version nobody can hear is tried last, not announced as refused.
			assertEquals(ReasonCode.SOUND_CODEC_MISSING, player.judge(lossless)[Part.SOUND_DECODER]?.reason)
			assertEquals(listOf(small.url), backend.engine.loadedUrls)
		}

	@Test
	fun aMeasuredFailureIsStillKnownByTheNextPlayer() =
		runTest {
			val storage = InMemoryStorage()
			val failure = EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, ReasonCode.MEASURED_DECODE_ERROR)
			val other = lossless.copy(url = "https://example.com/other-flac")
			// One file can be damaged, so two different files have to show the same failure.
			for (item in listOf(track, AskedTrack(SourceOffer("offer-2", listOf(other, small), emptyList())))) {
				val backend = DeviceEngine(FakeDeviceHost())
				playing(backend, storage, item)
				backend.engine.fire(CanonicalBackendEvent.ERROR, failure)
				runCurrent()
			}

			val next = playing(DeviceEngine(FakeDeviceHost()), storage)

			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, next.judge(lossless)[Part.SOUND_DECODER]?.reason)
		}
}
