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
import tv.nomercy.player.core.ports.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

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

	// One file is enough here: these cases are about which values a result holds for.
	private suspend fun nextSession(
		device: String = "box|14",
		playerVersion: String = "1",
	): MeasuredMemory = MeasuredMemory(device, storage, playerVersion, filesToBelieve = 1).also { it.load() }

	private suspend fun appSession(): MeasuredMemory = MeasuredMemory("box|14", storage, "1").also { it.load() }

	private val refused =
		MeasuredFailure(film.id, ReasonCode.MEASURED_DECODE_ERROR, atSeconds = 0.0, isFromStart = true)

	@Test
	fun judgeOptionsUseTheDeviceAndTheSelectedLoadLimit() {
		val hot =
			object : DeviceHost by UnaskedDeviceHost {
				override fun strains(): Set<DeviceStrain> = setOf(DeviceStrain.HEAT)
			}
		val options = SourceJudgeOptions(host = { hot })
		assertEquals(1920, options.loadSizeLimit)
		assertEquals(ReasonCode.DEVICE_HOT, SourceJudge(options).judge(film)[Part.VIDEO_DECODER]?.reason)
		val larger = options.copy(loadSizeLimit = 3840, needsChip = true)
		assertTrue(larger.device().needsDecoderChip)
		assertTrue(SourceJudge(larger).judge(film)[Part.VIDEO_DECODER]?.reason != ReasonCode.DEVICE_HOT)
	}

	@Test
	fun judgeOptionsCombineLiveRestrictionsWithEarlierMeasurements() {
		val limit = restriction(Part.SCREEN, ReasonCode.DEVICE_BUSY)
		val options =
			SourceJudgeOptions(
				host = { UnaskedDeviceHost },
				measured = { _, _ -> listOf(refused) },
				restrictions = { listOf(limit) },
			)
		val verdicts = SourceJudge(options).judge(film)
		assertEquals(ReasonCode.DEVICE_BUSY, verdicts[Part.SCREEN]?.reason)
		assertEquals(ReasonCode.MEASURED_DECODE_ERROR, verdicts[Part.VIDEO_DECODER]?.reason)
	}

	private fun restriction(
		part: Part,
		reason: ReasonCode,
	): Restriction =
		Restriction(
			part = part,
			reason = reason,
			property = "available",
			source = FactValue.Number(1.0),
			device = FactValue.Number(0.0),
		)

	@Test
	fun onlyAnUnrestrictedFailureIsKeptForTheSelectedScreenAndTime() =
		runTest {
			val clock = SetClock()
			var screen = "projector"
			val limit = restriction(Part.VIDEO_DECODER, ReasonCode.DECODERS_IN_USE)
			var restrictions = listOf(limit)
			val options =
				MeasuredMemoryOptions(
					device = "display",
					storage = storage,
					outputs = { OutputNames(screen = screen) },
					filesToBelieve = 1,
					askAgainAfter = 2,
					restrictions = { restrictions },
				)
			val memory = MeasuredMemory(options, clock)
			val dropped = refused.copy(reason = ReasonCode.MEASURED_DROPPED_FRAMES)
			memory.add(film, dropped)
			assertTrue(memory.find(film).isEmpty())
			restrictions = emptyList()
			memory.add(film, dropped)
			assertEquals(1, memory.find(film).size)
			screen = "monitor"
			assertTrue(memory.find(film).isEmpty())
			screen = "projector"
			clock.millis += 2_000
			assertTrue(memory.find(film).isEmpty())
		}

	/** A clock the test moves by hand. */
	private class SetClock(
		var millis: Long = 1_000,
	) : Clock {
		override fun now(): Long = millis
	}

	private suspend fun twoBadFiles(
		memory: MeasuredMemory,
		failure: MeasuredFailure,
	) {
		memory.add(film.copy(id = "v:one", url = "/one/master.m3u8"), failure)
		memory.add(film.copy(id = "v:two", url = "/two/master.m3u8"), failure)
	}

	@Test
	fun whatADamagedFileCanCauseIsNeverKept() =
		runTest {
			val fromTheFile =
				listOf(
					refused.copy(isFromStart = false, atSeconds = 300.0),
					MeasuredFailure(film.id, ReasonCode.MEASURED_BLACK_PICTURE, atSeconds = 12.0),
					MeasuredFailure(film.id, ReasonCode.MEASURED_NO_SOUND, atSeconds = 12.0),
					MeasuredFailure(film.id, ReasonCode.MEASURED_DROPPED_FRAMES, atSeconds = 12.0),
					refused.copy(reason = ReasonCode.SOURCE_PROTECTED),
					refused.copy(reason = ReasonCode.SOURCE_CORRUPT),
					refused.copy(reason = ReasonCode.NETWORK_UNREACHABLE),
				)
			fromTheFile.forEach { failure -> twoBadFiles(appSession(), failure) }

			assertEquals(emptyList(), appSession().find(film))
		}

	@Test
	fun whatTheDeviceCannotIsKeptAfterTwoFiles() =
		runTest {
			val reasons =
				listOf(
					ReasonCode.MEASURED_DECODE_ERROR,
					ReasonCode.MEASURED_BLACK_PICTURE,
					ReasonCode.MEASURED_NO_SOUND,
					ReasonCode.MEASURED_DROPPED_FRAMES,
				)
			reasons.forEach { reason ->
				val memory = MeasuredMemory("device of $reason", storage, "1")
				memory.add(film.copy(id = "v:one", url = "/one/master.m3u8"), refused.copy(reason = reason))
				assertEquals(emptyList(), memory.find(film), "$reason after one file")

				memory.add(film.copy(id = "v:two", url = "/two/master.m3u8"), refused.copy(reason = reason))
				val next = MeasuredMemory("device of $reason", storage, "1").also { it.load() }
				assertEquals(listOf(reason), next.find(film).map { it.reason })
			}
		}

	@Test
	fun aFileThatPlaysAndOneThatDoesNotKeepNothing() =
		runTest {
			val black = refused.copy(reason = ReasonCode.MEASURED_BLACK_PICTURE)
			val memory = appSession()
			memory.add(film.copy(id = "v:bad", url = "/bad/master.m3u8"), black)
			memory.played(film.copy(id = "v:good", url = "/good/master.m3u8"), PlaybackProof(true, true))
			memory.add(film.copy(id = "v:worse", url = "/worse/master.m3u8"), black)

			assertEquals(emptyList(), memory.find(film))
		}

	@Test
	fun aRefusalIsAskedAgainAfterSevenDays() =
		runTest {
			val clock = SetClock()
			val memory = MeasuredMemory("box|14", storage, "1", clock = clock)
			twoBadFiles(memory, refused)

			clock.millis += 7.days.inWholeMilliseconds - 1
			assertEquals(1, memory.find(film).size)

			clock.millis += 1
			assertEquals(emptyList(), memory.find(film))
		}

	@Test
	fun twoDifferentFilesMakeTheShapeRefused() =
		runTest {
			appSession().add(film.copy(id = "v:one", url = "/one/master.m3u8"), refused)
			appSession().add(film.copy(id = "v:two", url = "/two/master.m3u8"), refused)

			assertEquals(listOf(refused), appSession().find(film))
		}

	@Test
	fun aFileThatPlaysClearsTheShape() =
		runTest {
			appSession().add(film.copy(id = "v:one", url = "/one/master.m3u8"), refused)
			appSession().played(film, PlaybackProof(picture = true, sound = true))
			appSession().add(film.copy(id = "v:two", url = "/two/master.m3u8"), refused)

			assertEquals(emptyList(), appSession().find(film))
		}

	@Test
	fun oneBadFileNeverBlocksAnotherOne() =
		runTest {
			val bad = film.copy(id = "v:bad", url = "/bad/master.m3u8?token=1")
			appSession().add(bad, refused)
			appSession().add(bad.copy(url = "/bad/master.m3u8?token=2"), refused)

			assertEquals(emptyList(), appSession().find(film))
		}

	@Test
	fun whatAnEarlierVersionKeptIsDropped() =
		runTest {
			val entry = """{"reason":"measured_black_picture","atSeconds":1.0}"""
			val key = """|hls_fmp4|[h265, 3840, 2160, 60, 10, hdr10, null, null, null]"""
			val kept = """{"measuredOn":"1|box|14","results":{"$key":$entry}}"""
			storage.set("nm-measured-sources", kept)
			storage.set("nm-measured-sources-2", kept)
			storage.set("nm-measured-sources-3", kept)

			assertEquals(emptyList(), nextSession().find(film))
			assertNull(storage.get("nm-measured-sources"))
			assertNull(storage.get("nm-measured-sources-2"))
			assertNull(storage.get("nm-measured-sources-3"))
		}

	@Test
	fun aMeasuredPictureIsKnownInTheNextSessionForEveryFileWithTheSameValues() =
		runTest {
			nextSession().add(film, refused)

			val sameValues = film.copy(id = "v:other", url = "/other/master.m3u8")
			assertEquals(listOf(refused.copy(sourceId = "v:other")), nextSession().find(sameValues))
		}

	@Test
	fun whatTheSystemHadAnsweredIsKeptWithWhatHappened() =
		runTest {
			nextSession().add(film, refused, answered = "video_decoder=supported")

			val stored: String = storage.get("nm-measured-sources-4").orEmpty()
			assertTrue("video_decoder=supported" in stored, stored)
		}

	@Test
	fun anotherValueIsNotMeasuredYet() =
		runTest {
			val memory = nextSession()
			memory.add(film, refused)

			assertEquals(emptyList(), memory.find(film.copy(video = film.video?.copy(frameRate = 24.0))))
			assertEquals(emptyList(), memory.find(film.copy(container = SourceContainer.MKV)))
		}

	@Test
	fun anUpdateOfThePlayerOrTheSystemAsksAgain() =
		runTest {
			nextSession().add(film, refused)

			assertEquals(emptyList(), nextSession(playerVersion = "2").find(film))
			assertEquals(emptyList(), nextSession(device = "box|15").find(film))
		}

	@Test
	fun aFailureCountsOnlyForTheScreenOrTheOutputItWasMeasuredOn() =
		runTest {
			val bedroom = OutputNames(screen = "bedroom tv", sound = "tv speakers")
			var names: OutputNames = bedroom
			val memory = MeasuredMemory("box|14", storage, outputNames = { names }, filesToBelieve = 1)
			memory.add(film, refused)
			memory.add(film, refused.copy(isSoundDecoder = true))

			// True: a result of the sound.
			fun found(): List<Boolean> = memory.find(film).map { it.isSoundDecoder }
			names = bedroom.copy(screen = "living room tv")
			assertEquals(listOf(true), found())
			names = bedroom.copy(sound = "receiver")
			assertEquals(listOf(false), found())
			names = bedroom
			assertEquals(listOf(false, true), found())
		}

	@Test
	fun silenceIsKeptForTheSoundAndNotForThePicture() =
		runTest {
			val memory = nextSession()
			memory.add(film, refused.copy(isSoundDecoder = true))

			val sameSound = film.copy(video = film.video?.copy(codec = VideoCodec.H264))
			assertEquals(listOf(true), memory.find(sameSound).map { it.isSoundDecoder })
			assertEquals(emptyList(), memory.find(film, SoundFacts(SoundCodec.AAC, channels = 2)))
		}

	@Test
	fun whatOnlyOneSideTellsMakesNoOtherSource() =
		runTest {
			val memory = nextSession()
			val played = VideoFacts(VideoCodec.H264, 1920, 1080, frameRate = 23.976, bitDepth = 8, range = null)
			memory.add(film.copy(video = played), refused)

			val offered =
				played.copy(frameRate = 24.0, range = VideoRange.SDR, codecTag = "avc1.640028", bitrate = 8_000_000)
			assertEquals(listOf(refused), memory.find(film.copy(video = offered)))
		}

	/** The versions of a DTS track that count as silent after [silent] gave no sound. */
	private suspend fun silentVersionsAfter(silent: String?): List<String?> {
		val memory = nextSession(device = "$silent")
		val track = SoundFacts(SoundCodec.DTS, channels = 6)
		memory.add(film.copy(sound = listOf(track.copy(version = silent))), refused.copy(isSoundDecoder = true))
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
			memory.add(unnamed, refused.copy(isSoundDecoder = true))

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
				memory.add(film.copy(video = picture), refused)

				assertEquals(listOf(refused), memory.find(film.copy(video = picture)), "$picture")
				assertEquals(emptyList(), memory.find(film), "$picture")
			}
		}

	@Test
	fun aSoundDecoderThatStoppedIsNotKeptForThePicture() =
		runTest {
			val memory = nextSession()
			val stopped = refused.copy(reason = ReasonCode.MEASURED_DECODE_ERROR, isSoundDecoder = true)
			memory.add(film, stopped)

			assertEquals(listOf(stopped), memory.find(film))
			assertEquals(emptyList(), memory.find(film.copy(sound = emptyList())))
		}

	@Test
	fun aFaultOfThisMomentIsNeverKept() =
		runTest {
			val memory = nextSession()
			memory.add(film, refused.copy(reason = ReasonCode.DECODERS_IN_USE))
			memory.add(film, refused.copy(reason = ReasonCode.NETWORK_UNREACHABLE))

			assertEquals(emptyList(), memory.find(film))
			assertNull(storage.get("nm-measured-sources-4"))
		}
}
