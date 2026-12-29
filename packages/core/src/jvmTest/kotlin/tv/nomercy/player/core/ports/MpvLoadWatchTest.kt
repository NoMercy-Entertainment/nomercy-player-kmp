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
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.natives.libmpv.MpvEndFile
import tv.nomercy.player.core.natives.libmpv.MpvEndFileReason
import tv.nomercy.player.core.natives.libmpv.MpvEvent
import tv.nomercy.player.core.natives.libmpv.MpvEventId
import tv.nomercy.player.core.player.RecoveryLimits
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LIMIT_SECONDS: Int = 1
private const val PAST_THE_LIMIT_MS: Long = 2_000L
private const val DEADLINE_MS: Long = 5_000L
private const val UNKNOWN_FORMAT: Int = -17

/** A file that never loads and never gets an end from mpv ends with an error of its own. */
class MpvLoadWatchTest {
	private val events = LinkedBlockingQueue<MpvEvent.ByReference>()
	private val errors: MutableList<Any?> = CopyOnWriteArrayList()

	private fun loading(mpv: FakeLibMpv): MpvVideoBackend {
		val engine = MpvVideoBackend(mpv.library, witness = null)
		engine.useRecoveryLimits { RecoveryLimits().apply { silentPieceSeconds = LIMIT_SECONDS } }
		engine.on(CanonicalBackendEvent.ERROR) { errors += it }
		runBlocking { engine.load("film.mkv", LoadOptions()) }
		return engine
	}

	private fun silent() = FakeLibMpv(nextEvent = { events.poll(20, TimeUnit.MILLISECONDS) })

	private fun waitForAnError() {
		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (errors.isEmpty() && System.currentTimeMillis() < deadline) Thread.onSpinWait()
	}

	private fun reported(): List<Triple<String, ReasonCode?, Part?>> =
		errors.map { it as EngineFailure }.map { Triple(it.code, it.reason, it.part) }

	@Test
	fun aFileThatNeverLoadsEndsOnceWithAStalledLine() {
		val mpv: FakeLibMpv = silent()
		val engine: MpvVideoBackend = loading(mpv)

		waitForAnError()
		Thread.sleep(PAST_THE_LIMIT_MS)
		engine.release()

		assertEquals(
			listOf<Triple<String, ReasonCode?, Part?>>(
				Triple("core:network/stalled", ReasonCode.NETWORK_UNREACHABLE, Part.LINE),
			),
			reported(),
		)
		assertEquals(listOf("stop"), mpv.commands.last())
	}

	@Test
	fun aFileThatOpenedIsNotAStalledOne() {
		val engine: MpvVideoBackend = loading(FakeLibMpv(mapOf("track-list/count" to "1")))

		Thread.sleep(PAST_THE_LIMIT_MS)
		engine.release()

		assertEquals(emptyList(), reported())
	}

	@Test
	fun aStoppedFileIsNotAStalledOne() {
		val engine: MpvVideoBackend = loading(silent())

		engine.stop()
		Thread.sleep(PAST_THE_LIMIT_MS)
		engine.release()

		assertEquals(emptyList(), reported())
	}

	@Test
	fun aFileMpvCannotReadBlamesTheContainerAndNothingLater() {
		val ended = MpvEndFile.ByReference(Memory(64))
		ended.reason = MpvEndFileReason.ERROR
		ended.error = UNKNOWN_FORMAT
		ended.write()
		val engine: MpvVideoBackend = loading(silent())

		events.put(
			MpvEvent.ByReference().apply {
				eventId = MpvEventId.END_FILE
				data = ended.pointer
			},
		)
		waitForAnError()
		Thread.sleep(PAST_THE_LIMIT_MS)
		engine.release()

		assertEquals(listOf(ReasonCode.CONTAINER_UNSUPPORTED to Part.CONTAINER), reported().map { it.second to it.third })
	}
}
