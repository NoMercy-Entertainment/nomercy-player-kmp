// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.jna.Memory
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.PlaybackProof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.natives.libmpv.MpvEndFile
import tv.nomercy.player.core.natives.libmpv.MpvEndFileReason
import tv.nomercy.player.core.natives.libmpv.MpvEvent
import tv.nomercy.player.core.natives.libmpv.MpvEventId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val FILM: String = "https://media.example.com/films/a/film.mkv"
private const val OTHER_FILM: String = "https://media.example.com/films/b/film.mkv"
private const val UNSUPPORTED: Int = -18
private const val DEADLINE_MS: Long = 5_000L
private const val HWDEC: String = "hwdec"
private const val HWDEC_USED: String = "hwdec-current"
private const val ON_CHIP: String = "d3d11va-copy"
private const val OFF_CHIP: String = "no"
private const val TIME_POSITION: String = "time-pos"

class MpvChipFallbackTest {
	private val playing: MutableMap<String, String> =
		ConcurrentHashMap(
			mapOf(
				HWDEC_USED to ON_CHIP,
				"video-format" to "h264",
				"video-params/w" to "1920",
				"video-params/h" to "1080",
				"video-dec-params/pixelformat" to "nv12",
				TIME_POSITION to "42.0",
			),
		)
	private val events = LinkedBlockingQueue<MpvEvent.ByReference>()
	private val mpv = FakeLibMpv(playing, nextEvent = { events.poll(20, TimeUnit.MILLISECONDS) })
	private val memory = MeasuredMemory("test device")
	private val errors: MutableList<Any?> = CopyOnWriteArrayList()

	private fun opened(url: String): MpvVideoBackend {
		val backend = MpvVideoBackend(mpv.library)
		val started = CountDownLatch(1)
		val previous = loads().size
		backend.measuredMemory(memory)
		backend.on(CanonicalBackendEvent.ERROR) { errors += it }
		backend.on(BackendEvents.TIME_UPDATE) {
			if (loads().size > previous) started.countDown()
		}
		runBlocking { backend.load(url, LoadOptions(autoplay = true)) }
		assertTrue(started.await(DEADLINE_MS, TimeUnit.MILLISECONDS), "no time update after loadfile")
		return backend
	}

	private fun waitUntil(isDone: () -> Boolean) {
		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (!isDone() && System.currentTimeMillis() < deadline) Thread.onSpinWait()
	}

	private fun loads(): List<String> = mpv.commands.filter { it.first() == "loadfile" }.map { it[1] }

	private fun fail() {
		val ended = MpvEndFile.ByReference(Memory(64))
		ended.reason = MpvEndFileReason.ERROR
		ended.error = UNSUPPORTED
		ended.write()
		events.put(
			MpvEvent.ByReference().apply {
				eventId = MpvEventId.END_FILE
				data = ended.pointer
			},
		)
	}

	@Test
	fun aFailureOfThePreviousFilmDuringLoadDoesNotRestartItOrFailTheNextFilm() {
		val backend = opened(FILM)
		try {
			backend.on(BackendEvents.LOAD_START) {
				fail()
				// The pump takes the next event only after it handled the failure.
				events.put(MpvEvent.ByReference().apply { eventId = MpvEventId.START_FILE })
				waitUntil { events.isEmpty() }
				assertTrue(events.isEmpty())
			}
			runBlocking { backend.load(OTHER_FILM, LoadOptions(autoplay = true)) }

			assertEquals(listOf(FILM, OTHER_FILM), loads())
			assertEquals(emptyList(), errors.toList())
		} finally {
			backend.release()
		}
	}

	@Test
	fun aFileThatFailsOnTheChipGoesOnWithoutItAtTheSameSecond() {
		val backend: MpvVideoBackend = opened(FILM)

		fail()
		waitUntil { loads().size == 2 }
		backend.release()

		assertEquals(listOf(FILM, FILM), loads())
		assertEquals(OFF_CHIP, mpv.valuesOf(HWDEC).last())
		assertEquals("42.0", mpv.valuesOf("start").last())
		assertEquals(emptyList(), errors.toList())
	}

	@Test
	fun aSecondFailureIsReported() {
		val backend: MpvVideoBackend = opened(FILM)

		fail()
		waitUntil { loads().size == 2 }
		fail()
		waitUntil { errors.isNotEmpty() }
		backend.release()

		assertEquals(2, loads().size)
		assertEquals(1, errors.size)
	}

	@Test
	fun onTheProcessorAFailureIsReportedAtOnce() {
		playing[HWDEC_USED] = OFF_CHIP
		val backend: MpvVideoBackend = opened(FILM)

		fail()
		waitUntil { errors.isNotEmpty() }
		backend.release()

		assertEquals(listOf(FILM), loads())
	}

	@Test
	fun aVersionThatPlayedWithoutTheChipOpensWithoutItNextTime() {
		val first: MpvVideoBackend = opened(FILM)
		fail()
		waitUntil { loads().size == 2 }
		playing[HWDEC_USED] = OFF_CHIP
		playing[TIME_POSITION] = "50.0"
		waitUntil { memory.playsOffChip("/films/a/film.mkv") }
		first.release()

		opened("$FILM?token=other").release()
		assertEquals(OFF_CHIP, mpv.valuesOf(HWDEC).last())

		opened(OTHER_FILM).release()
		assertEquals("auto-copy-safe", mpv.valuesOf(HWDEC).last())
	}

	// The proof has no failure in it, and "no failure" also means that mpv ended the file.
	@Test
	fun aFilmThatPlaysWellStaysOnTheChip() {
		val commands: MutableList<String?> = mutableListOf()
		val fallback = MpvChipFallback(set = { _, _ -> }, command = { commands += it.first() })
		fallback.load(FILM)
		fallback.saw(ON_CHIP, 15.0)

		assertFalse(fallback.startsOverFor(PlaybackProof(picture = true, sound = false)))
		assertEquals(emptyList(), commands)
	}

	@Test
	fun aBrokenPictureOnTheChipIsTriedWithoutItAndAStutterIsNot() {
		val fallback = MpvChipFallback(set = { _, _ -> }, command = {})
		fallback.load(FILM)
		fallback.saw(ON_CHIP, 12.0)

		assertFalse(fallback.takeOver(MeasuredFailure("", ReasonCode.MEASURED_DROPPED_FRAMES, 12.0)))
		assertTrue(fallback.takeOver(MeasuredFailure("", ReasonCode.MEASURED_BLACK_PICTURE, 12.0)))
	}
}
