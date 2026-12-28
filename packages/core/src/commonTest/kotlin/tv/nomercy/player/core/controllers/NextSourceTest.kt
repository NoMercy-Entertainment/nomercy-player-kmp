// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SourceAction
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

private data class Film(
	override val offer: SourceOffer?,
	override val id: String = "film",
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

/** Has other track ids in every file, as a real engine does. */
private class FilmEngine(
	private val steps: MutableList<String>,
) : FakeVideoBackend() {
	val loads: MutableList<LoadOptions> = mutableListOf()

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		steps += "load ${url.substringAfterLast('/')} at ${opts.startPositionMs}"
		loads += opts
		val file: Int = loads.size
		audio = listOf("eng", "jpn").map { language -> AudioTrack("$file-$language", language, language) }
		subtitleTracks = listOf("eng", "nld").map { language -> SubtitleTrack("$file-$language", language, language) }
		chosenAudio = null
		chosenSubtitle = null
		super.load(url, opts)
	}
}

/** A player whose source fails while it plays, on a device that answers nothing. */
class NextSourceTest {
	private val steps: MutableList<String> = mutableListOf()
	private val engine = FilmEngine(steps)
	private val errors: MutableList<PlayerErrorEvent> = mutableListOf()

	private val large = version("v:0", height = 2160)
	private val small = version("v:1", height = 1080)
	private val target =
		RequestableSource("t:0", SourceContainer.HLS_FMP4, SourceAction.ENCODE, SourceAction.COPY, video = picture(1080))

	private fun picture(height: Int) = VideoFacts(VideoCodec.H264, height * 16 / 9, height)

	private fun version(
		id: String,
		height: Int,
	) = SourceVersion(id, "https://example.com/$height.mp4", SourceContainer.MP4, video = picture(height))

	private suspend fun TestScope.playing(vararg versions: SourceVersion): ComposedPlayer {
		val player = ComposedPlayer(backend = engine, video = engine, scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it }
		player.on(SourceEvents.Chosen) { steps += "chosen ${it.id}" }
		player.on(SourceEvents.Refused) { steps += "refused ${it.id}" }
		player.on(SourceEvents.Switched) { steps += "switched ${it.from} to ${it.to}" }
		var made = 0
		val requester =
			SourceRequester {
				val number: Int = ++made
				steps += "ask"
				SourceAnswer.Ready("https://example.com/live$number", seek = {}, release = { steps += "release $number" })
			}
		player.setup(PlayerConfig(sourceRequester = requester))
		player.load(Film(SourceOffer("offer-1", versions.toList(), listOf(target))))
		player.transport.play()
		engine.tick(61.5)
		steps.clear()
		return player
	}

	private fun TestScope.fail(
		reason: ReasonCode,
		id: String? = null,
	) {
		val failure = EngineFailure("ERROR_CODE_DECODING_FAILED", httpStatus = 0, reason)
		failure.measured = id?.let { MeasuredFailure(it, reason, engine.currentTime()) }
		engine.fire(CanonicalBackendEvent.ERROR, failure)
		runCurrent()
	}

	private fun TestScope.measure(
		reason: ReasonCode,
		id: String,
	) {
		engine.fire(CanonicalBackendEvent.SOURCE_MEASURED, MeasuredFailure(id, reason, engine.currentTime()))
		runCurrent()
	}

	@Test
	fun theNextSourceKeepsTheSecondTheTracksTheSpeedAndThePlayState() =
		runTest {
			val player = playing(large, small)
			player.audioTrack(engine.audio[1])
			player.subtitle(engine.subtitleTracks[1])
			player.playbackRate(1.5)
			fail(ReasonCode.MEASURED_DECODE_ERROR, "v:0")

			assertEquals(listOf("refused v:0", "load 1080.mp4 at 61500", "switched v:0 to v:1"), steps)
			assertEquals("jpn", engine.loads.last().preferredAudioLanguage)
			assertEquals("2-jpn" to "2-nld", player.audioTrack()?.id to player.subtitle()?.id)
			assertEquals(1.5, player.playbackRate())
			assertEquals(2, engine.playCount)
			assertEquals(emptyList(), errors)
		}

	@Test
	fun aPausedPlayerStaysPausedInTheNextSource() =
		runTest {
			playing(large, small).transport.pause()
			fail(ReasonCode.SOURCE_CORRUPT, "v:0")

			assertEquals(listOf("load 1080.mp4 at 61500", "chosen v:1"), steps, "a damaged file is no refusal")
			assertEquals(1, engine.playCount)
		}

	@Test
	fun aTargetThatBrokeIsReleasedAndThenNothingIsLeftOneTime() =
		runTest {
			playing()
			fail(ReasonCode.MEASURED_DECODE_ERROR, "t:0")
			fail(ReasonCode.MEASURED_DECODE_ERROR, "t:0")

			assertEquals(listOf("refused t:0", "release 1"), steps)
			val error: PlayerErrorEvent = errors.single()
			assertEquals("core:media/nothing-left" to ReasonCode.NOTHING_LEFT, error.code to error.reason)
			assertEquals(listOf<Any?>("film", "measured_decode_error"), listOf("id", "because").map { error.context[it] })
		}

	@Test
	fun aSourceThatStuttersMakesRoomUntilNothingPlaysBetter() =
		runTest {
			playing(large, small)
			measure(ReasonCode.MEASURED_DROPPED_FRAMES, "v:0")
			assertEquals(listOf("load 1080.mp4 at 61500", "switched v:0 to v:1"), steps)

			steps.clear()
			measure(ReasonCode.MEASURED_DROPPED_FRAMES, "v:1")
			assertEquals(emptyList(), steps, "nothing plays better, so it plays on")
		}

	@Test
	fun aPickedQualityWinsOverStutterUntilItFails() =
		runTest {
			val player = playing(large, small)
			player.quality(QualityLevel(height = 2160, bitrate = 20_000_000, codec = "avc1.640033"))
			measure(ReasonCode.MEASURED_DROPPED_FRAMES, "v:0")
			assertEquals(emptyList(), steps)

			fail(ReasonCode.MEASURED_DECODE_ERROR, "v:0")
			assertEquals(listOf("refused v:0", "load 1080.mp4 at 61500", "switched v:0 to v:1"), steps)
			assertEquals(false, player.hasPickedQuality)
		}

	@Test
	fun aFaultThatEverySourceHasKeepsTheSource() =
		runTest {
			playing(large, small)
			fail(ReasonCode.NETWORK_UNREACHABLE, "v:0")

			assertEquals(listOf("load 2160.mp4 at 61500"), steps)
		}

	@Test
	fun anEngineThatCannotNameTheVariantLeavesTheWholePlaylist() =
		runTest {
			val master = "https://example.com/master.m3u8"
			val variants = listOf(large, small).map { it.copy(url = master, variantUri = "${it.id}.m3u8") }
			playing(*variants.toTypedArray())
			fail(ReasonCode.MEASURED_DECODE_ERROR)

			assertEquals("load live1 at 61500", steps.single { it.startsWith("load") })
		}
}
