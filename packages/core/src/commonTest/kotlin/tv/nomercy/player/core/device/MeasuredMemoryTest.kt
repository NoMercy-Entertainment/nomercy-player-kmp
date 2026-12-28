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

	private suspend fun nextSession(
		device: String = "box|14",
		playerVersion: String = "1",
	): MeasuredMemory = MeasuredMemory(device, storage, playerVersion).also { it.load() }

	@Test
	fun aMeasuredPictureIsKnownInTheNextSessionForEveryFileWithTheSameValues() =
		runTest {
			nextSession().add(film, blackAt)

			val sameValues = film.copy(id = "v:other", url = "/other/master.m3u8")
			assertEquals(blackAt.copy(sourceId = "v:other"), nextSession().find(sameValues))
		}

	@Test
	fun anotherValueIsNotMeasuredYet() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt)

			assertNull(memory.find(film.copy(video = film.video?.copy(frameRate = 24.0))))
			assertNull(memory.find(film.copy(container = SourceContainer.MKV)))
		}

	@Test
	fun anUpdateOfThePlayerOrTheSystemAsksAgain() =
		runTest {
			nextSession().add(film, blackAt)

			assertNull(nextSession(playerVersion = "2").find(film))
			assertNull(nextSession(device = "box|15").find(film))
		}

	@Test
	fun silenceIsKeptForTheSoundAndNotForThePicture() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt.copy(reason = ReasonCode.MEASURED_NO_SOUND))

			val sameSound = film.copy(video = film.video?.copy(codec = VideoCodec.H264))
			assertEquals(ReasonCode.MEASURED_NO_SOUND, memory.find(sameSound)?.reason)
			assertNull(memory.find(film.copy(sound = listOf(SoundFacts(SoundCodec.AAC, channels = 2)))))
		}

	@Test
	fun aSoundDecoderThatStoppedIsNotKeptForThePicture() =
		runTest {
			val memory = nextSession()
			val stopped = blackAt.copy(reason = ReasonCode.MEASURED_DECODE_ERROR, isSoundDecoder = true)
			memory.add(film, stopped)

			assertEquals(stopped, memory.find(film))
			assertNull(memory.find(film.copy(sound = emptyList())))
		}

	@Test
	fun aFaultOfThisMomentIsNeverKept() =
		runTest {
			val memory = nextSession()
			memory.add(film, blackAt.copy(reason = ReasonCode.DECODERS_IN_USE))
			memory.add(film, blackAt.copy(reason = ReasonCode.NETWORK_UNREACHABLE))

			assertNull(memory.find(film))
			assertNull(storage.get("nm-measured-sources"))
		}
}
