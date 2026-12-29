// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeasuredMemoryTest {
	private val storage = InMemoryStorage()
	private val film =
		SourceVersion(
			id = "v:film",
			url = "/film/master.m3u8",
			container = SourceContainer.HLS_FMP4,
			video = VideoFacts(VideoCodec.H265, 3840, 2160, frameRate = 60.0, bitDepth = 10, range = VideoRange.HDR10),
			sound = listOf(SoundFacts(SoundCodec.EAC3, channels = 6)),
		)
	private val blackAt = MeasuredFailure(film.id, ReasonCode.MEASURED_BLACK_PICTURE, atSeconds = 12.0)

	// One file is enough here: these cases are about which values a result holds for.
	private suspend fun nextSession(
		device: String = "box|14",
		playerVersion: String = "1",
	): MeasuredMemory = MeasuredMemory(device, storage, playerVersion, filesToBelieve = 1).also { it.load() }

	private suspend fun appSession(): MeasuredMemory = MeasuredMemory("box|14", storage, "1").also { it.load() }

	@Test
	fun twoDifferentFilesMakeTheShapeRefused() =
		runTest {
			appSession().add(film.copy(id = "v:one", url = "/one/master.m3u8"), blackAt)
			appSession().add(film.copy(id = "v:two", url = "/two/master.m3u8"), blackAt)

			assertEquals(listOf(blackAt), appSession().find(film))
		}

	@Test
	fun aFileThatPlaysClearsTheShape() =
		runTest {
			appSession().add(film.copy(id = "v:one", url = "/one/master.m3u8"), blackAt)
			appSession().played(film, PlaybackProof(picture = true, sound = true))
			appSession().add(film.copy(id = "v:two", url = "/two/master.m3u8"), blackAt)

			assertEquals(emptyList(), appSession().find(film))
		}

	@Test
	fun oneBadFileNeverBlocksAnotherOne() =
		runTest {
			val bad = film.copy(id = "v:bad", url = "/bad/master.m3u8?token=1")
			appSession().add(bad, blackAt)
			appSession().add(bad.copy(url = "/bad/master.m3u8?token=2"), blackAt)

			assertEquals(emptyList(), appSession().find(film))
		}

	@Test
	fun whatAnEarlierVersionKeptIsDropped() =
		runTest {
			val entry = """{"reason":"measured_black_picture","atSeconds":1.0}"""
			val key = """|hls_fmp4|[h265, 3840, 2160, 60, 10, hdr10, null, null, null]"""
			storage.set("nm-measured-sources", """{"measuredOn":"1|box|14","results":{"$key":$entry}}""")

			assertEquals(emptyList(), nextSession().find(film))
			assertNull(storage.get("nm-measured-sources"))
		}

	@Test
	fun aMeasuredPictureIsKnownInTheNextSessionForEveryFileWithTheSameValues() =
		runTest {
			nextSession().add(film, blackAt)

			val sameValues = film.copy(id = "v:other", url = "/other/master.m3u8")
			assertEquals(listOf(blackAt.copy(sourceId = "v:other")), nextSession().find(sameValues))
		}

	@Test
	fun whatTheSystemHadAnsweredIsKeptWithWhatHappened() =
		runTest {
			nextSession().add(film, blackAt, answered = "video_decoder=supported")

			val stored: String = storage.get("nm-measured-sources-2").orEmpty()
			assertTrue("video_decoder=supported" in stored, stored)
			assertTrue(ReasonCode.MEASURED_BLACK_PICTURE.id in stored, stored)
		}

	@Test
	fun anotherValueIsNotMeasuredYet() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt)

			assertEquals(emptyList(), memory.find(film.copy(video = film.video?.copy(frameRate = 24.0))))
			assertEquals(emptyList(), memory.find(film.copy(container = SourceContainer.MKV)))
		}

	@Test
	fun anUpdateOfThePlayerOrTheSystemAsksAgain() =
		runTest {
			nextSession().add(film, blackAt)

			assertEquals(emptyList(), nextSession(playerVersion = "2").find(film))
			assertEquals(emptyList(), nextSession(device = "box|15").find(film))
		}

	@Test
	fun aFailureCountsOnlyForTheScreenOrTheOutputItWasMeasuredOn() =
		runTest {
			val bedroom = OutputNames(screen = "bedroom tv", sound = "tv speakers")
			var names: OutputNames = bedroom
			val memory = MeasuredMemory("box|14", storage, outputNames = { names }, filesToBelieve = 1)
			memory.add(film, blackAt)
			memory.add(film, blackAt.copy(reason = ReasonCode.MEASURED_NO_SOUND))

			fun found(): List<ReasonCode> = memory.find(film).map { it.reason }
			names = bedroom.copy(screen = "living room tv")
			assertEquals(listOf(ReasonCode.MEASURED_NO_SOUND), found())
			names = bedroom.copy(sound = "receiver")
			assertEquals(listOf(ReasonCode.MEASURED_BLACK_PICTURE), found())
			names = bedroom
			assertEquals(listOf(ReasonCode.MEASURED_BLACK_PICTURE, ReasonCode.MEASURED_NO_SOUND), found())
		}

	@Test
	fun silenceIsKeptForTheSoundAndNotForThePicture() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt.copy(reason = ReasonCode.MEASURED_NO_SOUND))

			val sameSound = film.copy(video = film.video?.copy(codec = VideoCodec.H264))
			assertEquals(listOf(ReasonCode.MEASURED_NO_SOUND), memory.find(sameSound).map { it.reason })
			assertEquals(emptyList(), memory.find(film, SoundFacts(SoundCodec.AAC, channels = 2)))
		}

	@Test
	fun stutterDoesNotHideTheSilenceOfTheSameSource() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt.copy(reason = ReasonCode.MEASURED_NO_SOUND))
			memory.add(film, blackAt.copy(reason = ReasonCode.MEASURED_DROPPED_FRAMES))

			val found: List<ReasonCode> = nextSession().find(film).map { it.reason }
			assertEquals(listOf(ReasonCode.MEASURED_DROPPED_FRAMES, ReasonCode.MEASURED_NO_SOUND), found)
		}

	@Test
	fun whatOnlyOneSideTellsMakesNoOtherSource() =
		runTest {
			val memory = nextSession()
			val played = VideoFacts(VideoCodec.H264, 1920, 1080, frameRate = 23.976, bitDepth = 8, range = null)
			memory.add(film.copy(video = played), blackAt)

			val offered =
				played.copy(frameRate = 24.0, range = VideoRange.SDR, codecTag = "avc1.640028", bitrate = 8_000_000)
			assertEquals(listOf(blackAt), memory.find(film.copy(video = offered)))
		}

	/** The versions of a DTS track that count as silent after [silent] gave no sound. */
	private suspend fun silentVersionsAfter(silent: String?): List<String?> {
		val memory = nextSession(device = "$silent")
		val track = SoundFacts(SoundCodec.DTS, channels = 6)
		memory.add(
			film.copy(sound = listOf(track.copy(version = silent))),
			blackAt.copy(reason = ReasonCode.MEASURED_NO_SOUND),
		)
		return listOf(null, "core", "hra", "hd_ma", "x").filter { version ->
			memory.find(film, track.copy(version = version)).isNotEmpty()
		}
	}

	@Test
	fun silenceHoldsForThatVersionOfTheSoundOnly() =
		runTest {
			assertEquals(listOf<String?>("hd_ma"), silentVersionsAfter("hd_ma"))
			assertEquals(listOf<String?>(null), silentVersionsAfter(null))
		}

	@Test
	fun aSoundWithoutACodecIsNotKept() =
		runTest {
			val memory = nextSession()
			val unnamed = film.copy(sound = listOf(SoundFacts(SoundCodec.OTHER, channels = 6)))
			memory.add(unnamed, blackAt.copy(reason = ReasonCode.MEASURED_NO_SOUND))

			assertEquals(emptyList(), memory.find(unnamed))
		}

	@Test
	fun anUnknownValueOfThePictureCountsOnlyWhereItIsUnknownToo() =
		runTest {
			val known: VideoFacts = checkNotNull(film.video)
			val incomplete: List<VideoFacts> =
				listOf(
					known.copy(frameRate = null),
					known.copy(bitDepth = null),
					known.copy(range = null),
					known.copy(chroma = null),
					known.copy(isInterlaced = null),
				)
			incomplete.forEach { picture ->
				val memory = nextSession(device = "$picture")
				memory.add(film.copy(video = picture), blackAt)

				assertEquals(listOf(blackAt), memory.find(film.copy(video = picture)), "$picture")
				assertEquals(emptyList(), memory.find(film), "$picture")
			}
		}

	@Test
	fun aSoundDecoderThatStoppedIsNotKeptForThePicture() =
		runTest {
			val memory = nextSession()
			val stopped = blackAt.copy(reason = ReasonCode.MEASURED_DECODE_ERROR, isSoundDecoder = true)
			memory.add(film, stopped)

			assertEquals(listOf(stopped), memory.find(film))
			assertEquals(emptyList(), memory.find(film.copy(sound = emptyList())))
		}

	@Test
	fun aFaultOfThisMomentIsNeverKept() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt.copy(reason = ReasonCode.DECODERS_IN_USE))
			memory.add(film, blackAt.copy(reason = ReasonCode.NETWORK_UNREACHABLE))

			assertEquals(emptyList(), memory.find(film))
			assertNull(storage.get("nm-measured-sources-2"))
		}
}
