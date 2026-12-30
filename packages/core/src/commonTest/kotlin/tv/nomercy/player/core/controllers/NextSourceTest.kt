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
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SourceAction
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.report.playbackReport
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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
	var brokenFile: String? = null

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		val name: String = url.substringAfterLast('/')
		steps += "load $name at ${opts.startPositionMs}"
		loads += opts
		if (name == brokenFile) {
			fire(CanonicalBackendEvent.PAUSE)
			error("$name does not open")
		}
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
	private var onRelease: (number: Int) -> Unit = { number -> steps += "release $number" }

	private val large = version("v:0", height = 2160)
	private val small = version("v:1", height = 1080)
	private val target =
		RequestableSource("t:0", SourceContainer.HLS_FMP4, SourceAction.ENCODE, SourceAction.COPY, video = picture(1080))

	private fun picture(height: Int) = VideoFacts(VideoCodec.H264, height * 16 / 9, height)

	private fun version(
		id: String,
		height: Int,
	) = SourceVersion(id, "https://example.com/$height.mp4", SourceContainer.MP4, video = picture(height))

	private fun inOnePlaylist(version: SourceVersion) =
		version.copy(url = "https://example.com/master.m3u8", variantUri = "${version.id}.m3u8")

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
				SourceAnswer.Ready("https://example.com/live$number", seek = {}, release = { onRelease(number) })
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
	fun anUnsupportedCodecStillLetsAnotherVersionPlay() =
		runTest {
			val player = playing(large, small)
			val failures = mutableListOf<ItemFailed>()
			player.on(CoreEvents.ItemFailed) { failures += it }
			val failure = EngineFailure(CoreErrorCodes.CODEC_UNSUPPORTED, 0, ReasonCode.VIDEO_CODEC_MISSING)
			failure.part = Part.VIDEO_DECODER
			engine.fire(CanonicalBackendEvent.ERROR, failure)
			testScheduler.runCurrent()

			assertEquals("switched v:0 to v:1", steps.last())
			assertEquals(2, engine.playCount)
			assertEquals(emptyList(), failures)
			assertEquals(emptyList(), errors)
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
			val player = playing(large, small)
			val told: MutableList<ReasonCode> = mutableListOf()
			player.on(SourceEvents.Switched) { told += it.because.reason }
			player.transport.pause()
			fail(ReasonCode.SOURCE_CORRUPT, "v:0")

			assertEquals(listOf("load 1080.mp4 at 61500", "switched v:0 to v:1"), steps, "a damaged file is no refusal")
			assertEquals(listOf(ReasonCode.SOURCE_CORRUPT), told, "a change the viewer did not pick is never silent")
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
	fun aServerThatFailsOneSourceIsAskedForOneOtherAndThenTheErrorEnds() =
		runTest {
			val player = playing(large, small)
			val warned: MutableList<ReasonCode?> = mutableListOf()
			player.on(CoreEvents.Warning) { warned += it.reason }
			fail(ReasonCode.SERVER_ERROR, "v:0")

			assertEquals(listOf("load 1080.mp4 at 61500", "switched v:0 to v:1"), steps)
			assertEquals(listOf<ReasonCode?>(ReasonCode.SERVER_ERROR), warned)
			assertEquals(emptyList(), errors)

			steps.clear()
			val again = EngineFailure(CoreErrorCodes.SERVER_ERROR, httpStatus = 500, ReasonCode.SERVER_ERROR)
			engine.fire(CanonicalBackendEvent.ERROR, again)
			runCurrent()

			assertEquals(emptyList(), steps)
			assertEquals(ReasonCode.SERVER_ERROR, errors.single().reason)
		}

	@Test
	fun anEngineThatCannotNameTheVariantLeavesTheWholePlaylist() =
		runTest {
			playing(inOnePlaylist(large), inOnePlaylist(small))
			fail(ReasonCode.MEASURED_DECODE_ERROR)

			assertEquals("load live1 at 61500", steps.single { it.startsWith("load") })
		}

	@Test
	fun aSilentVariantOpensItsPlaylistAgainWithoutIt() =
		runTest {
			val surround = large.copy(sound = listOf(SoundFacts(SoundCodec.EAC3, channels = 6)))
			val stereo = small.copy(sound = listOf(SoundFacts(SoundCodec.AAC, channels = 2)))
			playing(inOnePlaylist(surround), inOnePlaylist(stereo))
			measure(ReasonCode.MEASURED_NO_SOUND, "v:0")

			assertEquals(listOf("refused v:0", "load master.m3u8 at 61500", "switched v:0 to v:1"), steps)
			assertEquals(
				listOf("v:1"),
				engine.loads
					.last()
					.sources
					.map { it.id },
			)
		}

	@Test
	fun aSourceThatDoesNotLoadDuringAMoveMakesRoomForTheOneAfterIt() =
		runTest {
			val player = playing(large, small)
			player.on(CoreEvents.ItemFailed) { steps += "item failed" }
			engine.brokenFile = "1080.mp4"
			fail(ReasonCode.MEASURED_DECODE_ERROR, "v:0")

			val moves = listOf("load 1080.mp4 at 61500", "ask", "load live1 at 61500", "switched v:0 to t:0")
			assertEquals(listOf("refused v:0") + moves, steps)
			assertEquals(emptyList(), errors)
			assertEquals(2, engine.playCount, "the pause of the engine is no wish of the viewer")
		}

	@Test
	fun nothingIsLeftWhenTheLastSourceDoesNotLoadEither() =
		runTest {
			val player = playing(large)
			player.on(CoreEvents.ItemFailed) { steps += "item failed" }
			engine.brokenFile = "live1"
			fail(ReasonCode.MEASURED_DECODE_ERROR, "v:0")

			assertEquals(listOf("refused v:0", "ask", "load live1 at 61500", "release 1", "item failed"), steps)
			assertEquals(listOf("core:media/nothing-left"), errors.map { it.code })
		}

	@Test
	fun anItemWhoseFirstSourceDoesNotOpenStartsInTheNextOne() =
		runTest {
			val player = playing(small)
			player.on(CoreEvents.ItemFailed) { steps += "item failed" }
			engine.brokenFile = "2160.mp4"
			val film = Film(SourceOffer("offer-2", listOf(large, small), emptyList()), id = "film-2")
			player.load(film, LoadOptions(startPositionMs = 30_000))

			assertEquals(listOf("load 2160.mp4 at 30000", "load 1080.mp4 at 30000", "chosen v:1"), steps)
			assertEquals("film-2", player.context.loadedItemId)
		}

	@Test
	fun anItemOfWhichNoSourceOpensFailsOneTimeWithNothingLeft() =
		runTest {
			val failed: MutableList<String> = mutableListOf()
			val player = playing(small)
			player.on(CoreEvents.ItemFailed) { failed += it.error.code }
			engine.brokenFile = "2160.mp4"

			val film = Film(SourceOffer("offer-2", listOf(large), emptyList()), id = "film-2")
			assertFailsWith<PlayerError> { player.load(film) }
			assertEquals(listOf("core:media/nothing-left"), failed)
		}

	@Test
	fun oneReportSaysWhatWasOfferedRefusedAndSwitchedAndWhereTheSystemWasWrong() =
		runTest {
			val player = playing(large, small)
			fail(ReasonCode.MEASURED_DECODE_ERROR, "v:0")

			val report = player.playbackReport()

			assertEquals(setOf("v:0", "v:1", "t:0"), report.offered.keys)
			assertEquals(listOf("v:0"), report.refused.map { it.id })
			assertEquals(listOf("v:0" to "v:1"), report.switched.map { it.from to it.to })
			assertEquals(
				listOf("v:0" to ReasonCode.MEASURED_DECODE_ERROR),
				report.lies.map { it.sourceId to it.happened },
			)
			assertTrue("the system said yes, and then:\n  v:0: " in report.asText(), report.asText())
			assertTrue("frames dropped: not known\n" in report.asText(), report.asText())
		}

	@Test
	fun aLieAfterASwitchNamesTheAnswerForTheSourceThatPlayed() =
		runTest {
			val sound = listOf(SoundFacts(SoundCodec.AAC, channels = 2))
			val player = playing(large.copy(sound = sound), small.copy(sound = sound))
			fail(ReasonCode.MEASURED_DECODE_ERROR, "v:0")
			// What the system answered for v:1 while it still played.
			val said =
				player
					.playbackReport()
					.chosen
					?.verdicts
					?.get(Part.SOUND_OUTPUT)
			assertNotNull(said)
			measure(ReasonCode.MEASURED_NO_SOUND, "v:1")

			val report = player.playbackReport()

			// The silent source v:1 is left for the target, so the last lie is the one of v:1.
			assertEquals("t:0", report.chosen?.id)
			assertEquals("v:1" to said, report.lies.last().let { it.sourceId to it.answered })
		}

	@Test
	fun theReportHoldsNoAddressSecretAndKeepsWhereCountAndTraceId() =
		runTest {
			val player = playing(small)
			val address = "https://user:pw@example.com/film.m3u8?token=abc123"
			val sent =
				PlayerErrorEvent(
					code = CoreErrorCodes.SERVER_ERROR,
					message = "GET $address failed",
					severity = Severity.ERROR,
					scope = ErrorScope.core(),
					suggestion = "Open $address again.",
					context = mapOf("url" to address),
				)
			assertEquals(ErrorScope.core(), sent.where)
			sent.where = ErrorScope.plugin(address)
			sent.traceId = "trace-7"
			repeat(3) { player.context.emit(CoreEvents.Error, sent) }

			val report = player.playbackReport()

			listOf("abc123", "user:pw").forEach { secret ->
				assertTrue(secret !in report.asText(), report.asText())
				assertTrue(secret !in report.toString(), report.toString())
			}
			val kept: PlayerErrorEvent = report.failed.single()
			assertEquals(3 to "trace-7", kept.count to kept.traceId)
			assertTrue("trace-7" in report.asText() && "3 times" in report.asText(), report.asText())
			assertEquals(
				null,
				player
					.playbackReport()
					.failed
					.single()
					.count,
				"counting starts again after a report",
			)
		}

	@Test
	fun theReportCopiesTheTraceIdAndCountsAnItemFailureOnce() =
		runTest {
			val player = playing(small)
			val context: Map<String, Any?> = mapOf("traceId" to "00-abc-01")
			val failure = PlayerError("core:network/http-500", ErrorScope.core(), Severity.ERROR, "HTTP 500", context = context)
			val film = Film(SourceOffer("offer-2", listOf(large), emptyList()), id = "film-2")
			val told =
				PlayerErrorEvent(failure.code, "HTTP 500", Severity.ERROR, ErrorScope.core(), context = context)

			player.context.emit(CoreEvents.ItemFailed, ItemFailed(film, failure))
			player.context.emit(CoreEvents.Error, told)

			val kept: PlayerErrorEvent = player.playbackReport().failed.single()
			assertEquals(1 to "00-abc-01", kept.count to kept.traceId)
		}

	@Test
	fun theReportKeepsTheItemThatFailed() =
		runTest {
			val player = playing(small)
			engine.brokenFile = "2160.mp4"
			val film = Film(SourceOffer("offer-2", listOf(large), emptyList()), id = "film-2")
			assertFailsWith<PlayerError> { player.load(film) }

			val report = player.playbackReport()

			assertTrue(CoreErrorCodes.NOTHING_LEFT in report.failed.map { it.code }, report.asText())
			assertTrue(CoreErrorCodes.NOTHING_LEFT in report.asText(), report.asText())
		}

	@Test
	fun anAppThatFailsToReleaseIsToldAndStopsNoMove() =
		runTest {
			playing()
			onRelease = { error("the server is gone") }
			fail(ReasonCode.MEASURED_DECODE_ERROR, "t:0")

			assertEquals(listOf(CoreErrorCodes.CLEANUP_FAILED, CoreErrorCodes.NOTHING_LEFT), errors.map { it.code })
		}
}
