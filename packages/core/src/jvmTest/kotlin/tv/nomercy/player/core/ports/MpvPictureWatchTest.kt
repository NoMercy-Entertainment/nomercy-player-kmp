// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val FIRST_TYPE: String = "track-list/0/type"
private const val YES: String = "yes"
private const val WAIT_MS: Long = 1_000L
private const val LOOK_MS: Long = 250L
private const val DEADLINE_MS: Long = 5_000L
private const val SETTLE_MS: Long = 800L

/** A file that plays and shows no picture ends in an error, never in silence. */
class MpvPictureWatchTest {
	private val playing: MutableMap<String, String> =
		mutableMapOf(
			"pause" to "no",
			"track-list/count" to "1",
			FIRST_TYPE to "video",
		)

	private val watch = MpvPictureWatch(playing::get, WAIT_MS)

	// One look each LOOK_MS, as the poll of the engine does.
	private fun isMissingWithin(
		fromMs: Long,
		toMs: Long,
	): Boolean = (fromMs..toMs step LOOK_MS).map { watch.isMissing(it) }.any { it }

	@Test
	fun aPlayingFileWithoutAPictureIsMissingOnce() {
		assertFalse(isMissingWithin(0, WAIT_MS - LOOK_MS))
		assertTrue(isMissingWithin(WAIT_MS, WAIT_MS))
		assertFalse(isMissingWithin(WAIT_MS + LOOK_MS, WAIT_MS * 4))
	}

	@Test
	fun aDrawnPictureStartsTheWaitAgain() {
		assertFalse(isMissingWithin(0, WAIT_MS - LOOK_MS))
		watch.drawn(WAIT_MS - LOOK_MS)

		assertFalse(isMissingWithin(WAIT_MS, WAIT_MS * 2 - 2 * LOOK_MS))
		assertTrue(isMissingWithin(WAIT_MS * 2 - LOOK_MS, WAIT_MS * 2))
	}

	@Test
	fun aPausedBufferingOrSeekingFileIsNotCounted() {
		for (standing in listOf("pause", "paused-for-cache", "seeking")) {
			playing[standing] = YES
			assertFalse(isMissingWithin(0, WAIT_MS * 3), standing)
			playing[standing] = "no"
		}
	}

	@Test
	fun soundAloneAndCoverArtAreNoMissingPicture() {
		playing[FIRST_TYPE] = "audio"
		assertFalse(isMissingWithin(0, WAIT_MS * 3))

		playing[FIRST_TYPE] = "video"
		playing["track-list/0/albumart"] = YES
		assertFalse(isMissingWithin(0, WAIT_MS * 3))
	}

	@Test
	fun aFileThatEndsWithoutEverShowingAPictureIsMissingAtOnce() {
		playing["eof-reached"] = YES

		assertTrue(watch.isMissing(0))
	}

	@Test
	fun aMachineThatSleptIsNoWait() {
		assertFalse(isMissingWithin(0, LOOK_MS))
		assertFalse(watch.isMissing(WAIT_MS * 60))
	}

	@Test
	fun theEngineReportsItAsATypedErrorWithItsPart() {
		val mpv = FakeLibMpv(builtIn = playing)
		val errors: MutableList<Any?> = CopyOnWriteArrayList()
		val engine = MpvVideoBackend(mpv.library, witness = null, pictureWaitMs = WAIT_MS)
		engine.on(CanonicalBackendEvent.ERROR) { errors += it }
		engine.videoFrameSink(NoSink)

		val deadline: Long = System.currentTimeMillis() + DEADLINE_MS
		while (errors.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(LOOK_MS)
		Thread.sleep(SETTLE_MS)
		engine.release()

		val failure = errors.single() as EngineFailure
		assertEquals(ReasonCode.MEASURED_BLACK_PICTURE, failure.reason)
		assertEquals(Part.VIDEO_DECODER, failure.part)
		assertEquals(CoreErrorCodes.DECODE_FATAL_ALL, failure.code)
		assertTrue(failure.isFromStart, "a picture that was never drawn is a refusal from the start")
	}

	private object NoSink : VideoFrameSink {
		override fun format(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun display(picture: ByteBuffer): Unit = Unit
	}
}
