// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.jsonObject
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.core.ports.UnconfiguredPlatform
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

/** What an app hears when it asks the player about the device, on a TV with a receiver. */
class PlaybackCapabilitiesTest {
	private val devices = checkNotNull(handshakeResource("cases.json")["devices"]).jsonObject

	private fun playerOn(
		host: DeviceHost?,
		engine: FakeVideoBackend? = null,
		storage: Storage = InMemoryStorage(),
	): ComposedPlayer =
		ComposedPlayer(
			backend = engine ?: FakeMediaBackend(),
			video = engine,
			storage = storage,
			platform =
				object : Platform by UnconfiguredPlatform {
					override val deviceHost: DeviceHost? = host
				},
		)

	private val device = CaseDevice(checkNotNull(devices["tv_with_receiver"]).jsonObject, now = emptyList())
	private val television: ComposedPlayer = playerOn(device)

	/** Still reading when the player is asked its first question. */
	private class SlowStorage(
		private val storage: Storage,
	) : Storage by storage {
		override suspend fun <Value> getJSON(
			key: String,
			deserializer: DeserializationStrategy<Value>,
		): Value? {
			delay(READING_MS)
			return storage.getJSON(key, deserializer)
		}
	}

	private companion object {
		const val READING_MS = 200L
	}

	/** An engine that measured something and keeps it. */
	private class MeasuringBackend : FakeVideoBackend() {
		var memory: MeasuredMemory? = null

		override fun measuredMemory(memory: MeasuredMemory) {
			this.memory = memory
		}
	}

	private val film =
		SourceVersion(
			id = "film",
			url = "https://example.com/film.mkv",
			container = SourceContainer.MKV,
			bitrate = 8_000_000,
			video = VideoFacts(VideoCodec.AV1, 1920, 1080, frameRate = 24.0, bitDepth = 10, range = VideoRange.SDR),
		)

	@Test
	fun everyNameOfThePlayerHasAVerdictAndOtherHasNone() =
		runTest {
			val answer: PlaybackCapabilities = television.capabilities()

			assertEquals(SourceContainer.entries.map { it.id } - "other", answer.containers.keys.toList())
			assertEquals(VideoCodec.entries.map { it.id } - "Other", answer.video.keys.toList())
			assertEquals(listOf("sdr", "hdr10", "hdr10plus", "hlg", "dolbyvision"), answer.ranges.keys.toList())
			assertEquals(SoundCodec.entries.map { it.id } - "Other", answer.sound.keys.toList())
			assertEquals(answer.sound.keys, answer.output.keys)
		}

	@Test
	fun aCodecIsAnsweredByItselfAndTheOutputApartFromTheDecoder() =
		runTest {
			val answer: PlaybackCapabilities = television.capabilities()

			assertEquals(ReasonCode.SYSTEM_SAYS_YES, answer.containers["mkv"]?.reason)
			assertEquals(ReasonCode.CONTAINER_UNSUPPORTED, answer.containers["mp4"]?.reason)
			assertEquals(ReasonCode.SYSTEM_SAYS_SMOOTH, answer.video["H265"]?.reason)
			assertEquals(RefusalScope.Codec, (answer.video["Av1"] as? Verdict.Refused)?.scope)
			assertEquals(ReasonCode.SCREEN_SHOWS_RANGE, answer.ranges["hdr10"]?.reason)
			assertEquals(ReasonCode.SCREEN_HDR_FORMAT_UNSUPPORTED, answer.ranges["hlg"]?.reason)
			assertEquals(ReasonCode.SOUND_CODEC_MISSING, answer.sound["Eac3"]?.reason)
			assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, answer.output["Eac3"]?.reason)
		}

	@Test
	fun aSourceIsJudgedAgainstTheLineAsItIsMeasuredNow() =
		runTest {
			assertEquals(ReasonCode.LINE_NOT_MEASURED, television.judge(film)[Part.LINE]?.reason)

			television.bandwidthEstimator { 3_000_000 }
			val verdicts: Map<Part, Verdict> = television.judge(film)
			assertEquals(ReasonCode.LINE_TOO_SLOW, verdicts[Part.LINE]?.reason)
			assertEquals(ReasonCode.VIDEO_CODEC_MISSING, verdicts[Part.VIDEO_DECODER]?.reason)
		}

	@Test
	fun whatTheEngineMeasuredIsTheAnswerInTheNextSession() =
		runTest {
			val storage = InMemoryStorage()
			val engine = MeasuringBackend()
			playerOn(device, engine, storage).setup()
			val refused =
				MeasuredFailure(film.id, ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 0.0, isRefusedAtStart = true)
			val h265 = film.copy(video = film.video?.copy(codec = VideoCodec.H265))
			checkNotNull(engine.memory).add(h265, refused)
			checkNotNull(engine.memory).add(h265.copy(url = "https://example.com/second.mkv"), refused)

			val next: ComposedPlayer = playerOn(device, MeasuringBackend(), SlowStorage(storage))
			next.setup()
			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, next.judge(h265)[Part.VIDEO_DECODER]?.reason)
		}

	@Test
	fun aPlatformThatCannotBeAskedRefusesNothing() =
		runTest {
			val player: ComposedPlayer = playerOn(host = null)

			val answer: PlaybackCapabilities = player.capabilities()
			val asked: List<Verdict> =
				listOf(answer.containers, answer.video, answer.sound, answer.output).flatMap { it.values }
			assertEquals(emptyList(), asked.filterNot { it.isAnswer(AcceptedAnswer.NOT_KNOWN) })
			assertEquals(ReasonCode.SYSTEM_NO_ANSWER, player.judge(film)[Part.VIDEO_DECODER]?.reason)
		}

	@Test
	fun theEventsCarryTheNamesOfTheContract() {
		val names: List<String> =
			listOf(SourceEvents.Chosen.name, SourceEvents.Refused.name, SourceEvents.Switched.name)

		assertEquals(listOf("source:chosen", "source:refused", "source:switched"), names)
	}
}
