// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.core.ports.VideoBackend
import tv.nomercy.player.testing.FakeDeviceHost
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

private data class AskedFilm(
	override val offer: SourceOffer,
	override val id: String = "asked",
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

/** A player built as an app builds it: no platform, so the engine says which device this is. */
class EngineDeviceTest {
	private val hevc = version("hevc", VideoCodec.H265, bitrate = 8_000_000)
	private val avc = version("avc", VideoCodec.H264, bitrate = 4_000_000)
	private val film = AskedFilm(SourceOffer("offer-1", listOf(hevc, avc), emptyList()))

	private fun version(
		id: String,
		codec: VideoCodec,
		bitrate: Int,
	) = SourceVersion(
		id,
		"https://example.com/$id",
		SourceContainer.MP4,
		bitrate,
		video = VideoFacts(codec, width = 1920, height = 1080),
	)

	private class DeviceEngine(
		override val deviceHost: DeviceHost,
		val engine: FakeVideoBackend = FakeVideoBackend(),
	) : VideoBackend by engine {
		var memory: MeasuredMemory? = null

		override fun measuredMemory(memory: MeasuredMemory) {
			this.memory = memory
		}
	}

	private suspend fun TestScope.playing(
		backend: VideoBackend,
		storage: Storage,
		refused: MutableList<String> = mutableListOf(),
		item: AskedFilm = film,
	): NMVideoPlayer {
		val player = NMVideoPlayer(backend, video = backend, scope = backgroundScope, storage = storage)
		player.on(SourceEvents.Refused) { refused += "${it.id} ${it.verdict.reason}" }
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
			val refused: MutableList<String> = mutableListOf()

			playing(DeviceEngine(FakeDeviceHost(missingVideo = setOf(VideoCodec.H265))), InMemoryStorage(), refused)

			assertEquals(listOf("hevc ${ReasonCode.VIDEO_CODEC_MISSING}"), refused)
		}

	@Test
	fun aMeasuredFailureIsStillKnownByTheNextPlayer() =
		runTest {
			val storage = InMemoryStorage()
			val failure =
				MeasuredFailure(hevc.id, ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 0.0, isRefusedAtStart = true)
			val other = hevc.copy(url = "https://example.com/other-hevc")
			// One file can be damaged, so two different files have to show the same failure.
			for (file in listOf(hevc, other)) {
				val backend = DeviceEngine(FakeDeviceHost())
				playing(backend, storage)
				checkNotNull(backend.memory).add(file, failure)
				runCurrent()
			}

			val next = playing(DeviceEngine(FakeDeviceHost()), storage)

			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, next.judge(hevc)[Part.VIDEO_DECODER]?.reason)
		}
}
