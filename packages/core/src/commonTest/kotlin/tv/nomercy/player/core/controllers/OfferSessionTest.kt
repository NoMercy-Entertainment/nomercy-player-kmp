// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.DeviceStrain
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlaybackWishes
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.RequestableSource
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SourceAction
import tv.nomercy.player.core.device.SourceAnswer
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceRequest
import tv.nomercy.player.core.device.SourceRequester
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoDecoderFacts
import tv.nomercy.player.core.device.VideoDecoderHost
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.device.VideoRange
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val MASTER = "https://example.com/master.m3u8"

/** Two versions and one target, on a device that answers nothing: the largest picture is tried first. */
class OfferSessionTest {
	private val memory = MeasuredMemory("test device 1", filesToBelieve = 1)

	private val large = version("v:0", height = 2160, bitrate = 20_000_000)
	private val small = version("v:1", height = 1080, bitrate = 8_000_000)
	private val target =
		RequestableSource(
			id = "t:0",
			container = SourceContainer.HLS_FMP4,
			videoAction = SourceAction.ENCODE,
			soundAction = SourceAction.COPY,
			bitrate = 4_000_000,
			video = picture(1080),
		)
	private val offer = SourceOffer("offer-1", listOf(large, small), listOf(target))

	private val requests: MutableList<SourceRequest> = mutableListOf()
	private val seeks: MutableList<Double> = mutableListOf()
	private var releases: Int = 0
	private val made: SourceAnswer =
		SourceAnswer.Ready(
			url = "https://example.com/live.m3u8",
			seek = { seconds -> seeks += seconds },
			release = { releases += 1 },
		)
	private var lineBitrate: Int? = null

	private fun picture(height: Int) =
		VideoFacts(VideoCodec.H264, height * 16 / 9, height, frameRate = 24.0, bitDepth = 8, range = VideoRange.SDR)

	private fun version(
		id: String,
		height: Int,
		bitrate: Int,
	) = SourceVersion(id, "https://example.com/$height.mp4", SourceContainer.MP4, bitrate, picture(height))

	private fun session(
		offer: SourceOffer = this.offer,
		held: MeasuredMemory = memory,
		host: DeviceHost = UnaskedDeviceHost,
		answer: suspend () -> SourceAnswer = { made },
	) = OfferSession(
		offer,
		OfferDevice(host, held) { PlaybackWishes(lineBitrate = lineBitrate) },
		SourceRequester { request ->
			requests += request
			answer()
		},
	)

	private suspend fun OfferSession.next(
		reason: ReasonCode,
		atSeconds: Double,
	): SourceStart? = next(MeasuredFailure(playing?.id.orEmpty(), reason, atSeconds))

	@Test
	fun anExhaustedOfferNamesTheCodecTheDeviceRefused() {
		val missing =
			object : VideoDecoderHost {
				override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> =
					HostAnswer.Known(emptyList(), Proof.NotKnown)
			}
		val host =
			object : DeviceHost by ChangingDeviceHost() {
				override val videoDecoders: VideoDecoderHost = missing
			}
		val files = offer.copy(versions = listOf(large), targets = emptyList())
		val session = session(files, host = host)
		session.refused()
		val error = HeldOffer(TestItem("title"), files, session).nothingLeft()
		val player = ComposedPlayer(backend = FakeMediaBackend())

		assertEquals("This device cannot play H264 video.", player.errorText(error, "en"))
	}

	@Test
	fun theBestVersionPlaysWithoutARequest() =
		runTest {
			val start = session().open(atSeconds = 90.0)

			assertEquals(large.url to 90.0, start?.let { it.url to it.atSeconds })
			assertEquals(emptyList(), requests)
		}

	@Test
	fun everyFailureTakesTheNextSourceAtTheSameSecondAndNoneTwice() =
		runTest {
			val session = session()
			session.open(0.0)

			val second = session.next(ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 61.5)
			val third = session.next(ReasonCode.MEASURED_BLACK_PICTURE, atSeconds = 70.0)
			assertEquals(listOf("v:1" to 61.5, "t:0" to 70.0), listOfNotNull(second, third).map { it.source.id to it.atSeconds })
			assertEquals(70.0, requests.single().startSeconds)
			assertNull(session.next(ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 80.0), "nothing is left")
			assertEquals(1, releases)
		}

	@Test
	fun aProtectedVersionThatTheScreenRefusesIsTriedAgainNextTime() =
		runTest {
			val session = session()
			session.open(0.0)

			assertEquals("v:1", session.next(ReasonCode.SCREEN_HDCP_MISSING, atSeconds = 5.0)?.source?.id)
			assertEquals(ReasonCode.SCREEN_HDCP_MISSING, session.verdicts["v:0"]?.get(Part.SCREEN)?.reason)
			assertEquals("v:0", session().open(0.0)?.source?.id)
		}

	@Test
	fun aTargetThatOnlyStuttersPlaysOnUntilTheNextSourceIsLoaded() =
		runTest {
			lineBitrate = 5_000_000
			val session = session(offer.copy(versions = listOf(small)))
			assertEquals("t:0", session.open(0.0)?.source?.id)
			assertNull(session.next(ReasonCode.MEASURED_DROPPED_FRAMES, 10.0), "the line is too slow for the file")

			lineBitrate = 50_000_000
			assertEquals("v:1", session.next(ReasonCode.MEASURED_DROPPED_FRAMES, 20.0)?.source?.id)
			assertEquals(0, releases)
			session.targets.left()
			assertEquals(1, releases)
		}

	@Test
	fun silenceMovesOnlyToASourceThatIsHeard() =
		runTest {
			val surround = large.copy(sound = listOf(SoundFacts(SoundCodec.EAC3, channels = 6)))
			val stereo = small.copy(sound = listOf(SoundFacts(SoundCodec.AAC, channels = 2)))
			val session = session(offer.copy(versions = listOf(surround, stereo), targets = emptyList()))
			session.open(0.0)

			assertEquals("v:1", session.next(ReasonCode.MEASURED_NO_SOUND, 6.0)?.source?.id)
			assertNull(session.next(ReasonCode.MEASURED_NO_SOUND, 12.0), "the picture plays on")
			assertEquals("v:1", session.playing?.id)
		}

	@Test
	fun aNewerItemEndsTheOpenRequest() =
		runTest {
			val session = session(offer.copy(versions = emptyList())) { awaitCancellation() }
			val start = async { session.open(0.0) }
			runCurrent()
			session.targets.stopAsking()

			assertNull(start.await())
			assertEquals(0L, testScheduler.currentTime)
		}

	@Test
	fun aFailureIsRememberedForTheNextTimeAndBansNoCodec() =
		runTest {
			session().run {
				open(0.0)
				next(MeasuredFailure(large.id, ReasonCode.MEASURED_DECODE_ERROR, 5.0, isFromStart = true))
			}

			val start = session().open(0.0)
			assertEquals("v:1", start?.source?.id, "the same codec, another size")
		}

	@Test
	fun aBlackPictureTwiceSendsTheThirdFileStraightToAnotherVersion() =
		runTest {
			val twoFiles = MeasuredMemory("living room tv 1")
			listOf("first", "second").forEach { file ->
				val bad = large.copy(url = "https://example.com/$file.mp4")
				session(offer.copy(versions = listOf(bad, small)), held = twoFiles).run {
					open(0.0)
					val black = MeasuredFailure(large.id, ReasonCode.MEASURED_BLACK_PICTURE, 5.0, isFromStart = true)
					assertEquals("v:1", next(black)?.source?.id, "not the same version again")
				}
			}

			assertEquals("v:1", session(held = twoFiles).open(0.0)?.source?.id)
		}

	@Test
	fun stutterWhileTheDeviceIsHotIsNotKept() =
		runTest {
			val hot =
				object : DeviceHost by UnaskedDeviceHost {
					override fun strains(): Set<DeviceStrain> = setOf(DeviceStrain.HEAT)
				}
			val stutter = MeasuredFailure(large.id, ReasonCode.MEASURED_DROPPED_FRAMES, 8.0, isFromStart = true)
			session(host = hot).run {
				open(0.0)
				next(stutter)
			}

			assertEquals(emptyList(), memory.find(large))
		}

	@Test
	fun stutterMovesOnceAndNeverRefusesTheSource() =
		runTest {
			val session = session(offer.copy(targets = emptyList()))
			session.open(0.0)

			assertEquals("v:1", session.next(ReasonCode.MEASURED_DROPPED_FRAMES, 20.0)?.source?.id)
			assertNull(session.next(ReasonCode.MEASURED_DROPPED_FRAMES, 40.0), "both stutter, so the picture stays")
			assertEquals("v:0", session.next(ReasonCode.MEASURED_DECODE_ERROR, 50.0)?.source?.id, "rough is better than nothing")
		}

	@Test
	fun theLastSeekWinsWhileTheServerStillStarts() =
		runTest {
			val session = session(offer.copy(versions = emptyList())) { made.also { delay(1_000) } }
			val start = async { session.open(10.0) }
			runCurrent()
			session.seek(200.0)
			session.seek(300.0)

			assertEquals(300.0, start.await()?.atSeconds)
			assertEquals(10.0, requests.single().startSeconds)
			assertEquals(listOf(300.0), seeks)

			session.seek(400.0)
			assertEquals(listOf(300.0, 400.0), seeks, "a started target gets every seek")
		}

	@Test
	fun aFreshOfferIsRankedOneTimeAndASecondRefusalRemovesTheTargets() =
		runTest {
			val fresh = offer.copy(versions = emptyList())
			val session = session(fresh) { SourceAnswer.Refused(ReasonCode.OFFER_STALE, fresh) }

			assertNull(session.open(0.0))
			assertEquals(2, requests.size)
		}

	@Test
	fun anOfferRefreshDoesNotReopenTheSameFileThatJustFailed() =
		runTest {
			val original = offer.copy(versions = listOf(large))
			val repeated = large.copy(id = "v:again")
			val refreshed = SourceOffer("offer-refreshed", listOf(repeated), emptyList())
			val session = session(original) { SourceAnswer.Refused(ReasonCode.SERVER_BUSY, refreshed) }

			assertEquals(large.url, session.open(0.0)?.url)
			assertNull(session.next(ReasonCode.SERVER_ERROR, atSeconds = 12.0))
			assertEquals(listOf(target.id), requests.map { it.target.id })
			assertEquals(ReasonCode.SERVER_BUSY, session.because)
		}

	@Test
	fun anOfferRefreshKeepsAnotherRenditionOfTheSameFileAvailable() =
		runTest {
			val first = large.copy(url = MASTER, variantUri = "2160.m3u8", fileId = "film")
			val original = offer.copy(versions = listOf(first))
			val repeated = first.copy(id = "v:again", url = "$MASTER?revision=2")
			val lower = small.copy(url = repeated.url, variantUri = "1080.m3u8", fileId = first.fileId)
			val fresh = SourceOffer("refresh", listOf(repeated, lower), emptyList())
			val session = session(original) { SourceAnswer.Refused(ReasonCode.OFFER_STALE, fresh) }

			assertEquals(first, session.open(0.0)?.source)
			val next = session.next(ReasonCode.SERVER_ERROR, atSeconds = 12.0)

			assertEquals(lower, next?.source)
			assertEquals(listOf(lower), next?.sources)
			assertEquals(12.0, next?.atSeconds)
		}

	@Test
	fun aServerThatNeverAnswersIsARefusal() =
		runTest {
			val session = session(offer.copy(versions = emptyList())) { awaitCancellation() }

			assertNull(session.open(0.0))
			assertEquals(1, requests.size)
			assertEquals(ReasonCode.SYSTEM_NO_ANSWER, session.because)
		}

	@Test
	fun withoutARequesterOnlyVersionsPlay() =
		runTest {
			val session = OfferSession(offer.copy(versions = emptyList()), OfferDevice(UnaskedDeviceHost, memory))
			assertNull(session.open(0.0))
		}

	@Test
	fun automaticQualityKeepsTheVariantsThatDidNotFail() =
		runTest {
			val variants =
				listOf(2160, 1080, 720).map { height ->
					version("v:$height", height, height * 4_000).copy(url = MASTER, variantUri = "$height.m3u8")
				}
			val session = session(SourceOffer("offer-2", variants, emptyList()), answer = { made })

			assertEquals(listOf("v:2160", "v:1080", "v:720"), session.open(0.0)?.sources?.map { it.id })
			assertNull(session.next(ReasonCode.MEASURED_DROPPED_FRAMES, 5.0), "the engine steps down by itself")
			val next = session.next(ReasonCode.MEASURED_DECODE_ERROR, 9.0)
			assertEquals(MASTER to listOf("v:1080", "v:720"), next?.let { start -> start.url to start.sources.map { it.id } })
		}

	private val busy: SourceAnswer = SourceAnswer.Refused(ReasonCode.SERVER_BUSY, offer = null)
	private val onlyTargets = offer.copy(versions = emptyList())

	/** The large version is the only file, and this device could not decode it before. */
	private suspend fun originalRefused(): SourceOffer {
		val refused = MeasuredFailure(large.id, ReasonCode.MEASURED_DECODE_ERROR, 0.0, isFromStart = true)
		memory.add(large, refused)
		return offer.copy(versions = listOf(large))
	}

	private suspend fun OfferSession.endReason(): ReasonCode? {
		refused()
		assertNull(open(0.0))
		return because
	}

	@Test
	fun aBusyServerIsWhyATargetOnlyItemDoesNotPlay() =
		runTest {
			val session = session(onlyTargets) { busy }

			assertEquals(ReasonCode.SERVER_BUSY, session.endReason())
		}

	@Test
	fun aBusyServerIsNamedOverTheOriginalThatTheDeviceRefuses() =
		runTest {
			val session = session(originalRefused()) { busy }

			assertEquals(ReasonCode.SERVER_BUSY, session.endReason())
		}

	@Test
	fun aStaleOfferKeepsTheReasonOfTheDevice() =
		runTest {
			val empty = SourceOffer("offer-2", emptyList(), emptyList())
			val session = session(originalRefused()) { SourceAnswer.Refused(ReasonCode.OFFER_STALE, empty) }

			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, session.endReason())
		}

	@Test
	fun aTargetThatPlaysForgetsTheRefusalBeforeIt() =
		runTest {
			val answers = ArrayDeque(listOf(busy, made))
			val targets = listOf(target, target.copy(id = "t:1"))
			val session = session(onlyTargets.copy(targets = targets)) { answers.removeAt(0) }
			session.open(0.0)

			assertNull(session.next(ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 9.0))
			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, session.because)
		}

	@Test
	fun withoutATargetTheFirstFailureIsWhy() =
		runTest {
			val session = session(offer.copy(targets = emptyList()))
			session.open(0.0)
			session.next(ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 9.0)

			assertNull(session.next(ReasonCode.MEASURED_BLACK_PICTURE, atSeconds = 12.0))
			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, session.because)
		}

	@Test
	fun aSlowLineStillPlaysTheSmallestVersion() =
		runTest {
			val slow = OfferDevice(UnaskedDeviceHost, memory) { PlaybackWishes(lineBitrate = 1_000_000) }
			val start = OfferSession(offer, slow).open(0.0)
			assertEquals("v:1", start?.source?.id)
		}
}
