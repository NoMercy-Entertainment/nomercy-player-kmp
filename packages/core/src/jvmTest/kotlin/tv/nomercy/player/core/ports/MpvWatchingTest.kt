// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.jna.Memory
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.PlaybackProof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.natives.libmpv.MpvEndFile
import tv.nomercy.player.core.natives.libmpv.MpvEndFileReason
import tv.nomercy.player.core.natives.libmpv.MpvEvent
import tv.nomercy.player.core.natives.libmpv.MpvEventId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

private const val UNKNOWN_FORMAT: Int = -17
private const val LOADING_FAILED: Int = -13
private const val WAIT_SECONDS: Long = 5L

class MpvWatchingTest {
	private val properties: MutableMap<String, String> =
		mutableMapOf("container-fps" to "24", "demuxer-cache-duration" to "30", "speed" to "1")
	private val failures: MutableList<MeasuredFailure> = mutableListOf()
	private val watching =
		MpvWatching(properties::get) { _, payload ->
			if (payload is MeasuredFailure) failures += payload
		}

	// Ten of the 24 pictures of every second are let go.
	private fun play(seconds: IntRange) {
		seconds.forEach { second ->
			properties["time-pos"] = second.toString()
			properties["decoder-frame-drop-count"] = (second * 10).toString()
			watching.look(second * 1_000L)
		}
	}

	@Test
	fun droppedPicturesAreSaidOnceWithTheirPlace() {
		play(0..40)

		assertEquals(listOf(ReasonCode.MEASURED_DROPPED_FRAMES), failures.map { it.reason })
		assertEquals(10.0, failures.single().atSeconds)
	}

	@Test
	fun aPausedFilmIsNotMeasured() {
		properties["pause"] = "yes"

		play(0..40)

		assertEquals(emptyList(), failures)
	}

	private fun proofOfAPlayedFilm(hasDrawn: Boolean): PlaybackProof? {
		val proofs: MutableList<PlaybackProof> = mutableListOf()
		val looking =
			MpvWatching(properties::get, { hasDrawn }) { _, payload ->
				if (payload is PlaybackProof) proofs += payload
			}
		properties["audio-params/samplerate"] = "48000"
		(0..20).forEach { second ->
			properties["time-pos"] = second.toString()
			properties["decoder-frame-drop-count"] = "0"
			looking.look(second * 1_000L)
		}
		return proofs.singleOrNull()
	}

	@Test
	fun aFilmThatNeverDrewProvesNoPicture() {
		assertEquals(false, proofOfAPlayedFilm(hasDrawn = false)?.picture ?: false)
		assertEquals(true, proofOfAPlayedFilm(hasDrawn = true)?.picture)
	}

	@Test
	fun theNextSourceIsHeardAgain() {
		play(0..20)
		watching.newSource()

		play(0..20)

		assertEquals(2, failures.size)
	}

	@Test
	fun theErrorOfMpvBecomesAReason() {
		assertEquals(ReasonCode.CONTAINER_UNSUPPORTED, reasonOfMpvError(UNKNOWN_FORMAT))
		assertEquals(ReasonCode.UNEXPLAINED_ERROR, reasonOfMpvError(LOADING_FAILED))
	}

	@Test
	fun aFileThatEndsInAnErrorReportsTheFailureToThePlayer() {
		val events = LinkedBlockingQueue<MpvEvent.ByReference>()
		val mpv = FakeLibMpv(nextEvent = { events.poll(50, TimeUnit.MILLISECONDS) })
		val backend = MpvVideoBackend(mpv.library)
		val reported = CountDownLatch(1)
		var failure: EngineFailure? = null
		backend.on(CanonicalBackendEvent.ERROR) { payload ->
			failure = payload as? EngineFailure
			reported.countDown()
		}

		events.put(endedInError(UNKNOWN_FORMAT))
		reported.await(WAIT_SECONDS, TimeUnit.SECONDS)
		backend.release()

		assertEquals(ReasonCode.CONTAINER_UNSUPPORTED, failure?.reason)
	}

	private fun endedInError(error: Int): MpvEvent.ByReference {
		val ended = MpvEndFile.ByReference(Memory(64))
		ended.reason = MpvEndFileReason.ERROR
		ended.error = error
		ended.write()
		return MpvEvent.ByReference().apply {
			eventId = MpvEventId.END_FILE
			data = ended.pointer
		}
	}
}
