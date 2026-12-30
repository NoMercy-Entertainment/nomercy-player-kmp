// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val PICTURE_LINE: String = "NULL: non-existing PPS 2 referenced"
private const val SOUND_LINE: String = "Error decoding audio."
private const val FFMPEG: String = "ffmpeg"
private const val DEMUXER: String = "ffmpeg/demuxer"

/** The lines are what libmpv logged on the testbed's fault clips. */
class MpvSignsTest {
	private val signs = MpvSigns()

	private fun told(
		prefix: String,
		line: String,
		times: Int,
	): List<MpvSign> = List(times) { signs.take(prefix, line) }.filterNotNull()

	@Test
	fun manyDecodeErrorsAreOneDamageForEachSource() {
		assertEquals(listOf<MpvSign>(MpvSign.Damaged(Part.VIDEO_DECODER)), told(FFMPEG, PICTURE_LINE, 40))
		assertEquals(emptyList(), told("ad", SOUND_LINE, 40))

		signs.restart()

		assertEquals(listOf<MpvSign>(MpvSign.Damaged(Part.SOUND_DECODER)), told("ad", SOUND_LINE, 76))
	}

	@Test
	fun theFewErrorsOfACutOffFileAreNoDamage() {
		assertEquals(emptyList(), told("ad", SOUND_LINE, 2))
	}

	@Test
	fun aSkippedSegmentIsALostPiece() {
		val line = "hls: Segment 1 of playlist 0 failed too many times, skipping"

		assertEquals(MpvSign.PieceLost(1L, 0), signs.take(DEMUXER, line))
	}

	@Test
	fun onlyAdjacentLossesOnTheSamePlaylistCountTogether() {
		fun missing(
			sequence: Int,
			playlist: Int,
		): Int {
			val line = "hls: Segment $sequence of playlist $playlist failed too many times, skipping"
			val sign = signs.take(DEMUXER, line)
			require(sign is MpvSign.PieceLost)
			return sign.inARow
		}

		assertEquals(1, missing(1, 0))
		assertEquals(1, missing(2, 1))
		assertEquals(2, missing(2, 0))
		assertEquals(2, missing(2, 0))
		assertEquals(1, missing(4, 0))
		signs.restart()
		assertEquals(1, missing(5, 0))
	}

	@Test
	fun theLastPieceCountsFromTheMediaSequenceOfItsOwnPlaylist() {
		val lines = listOf("#EXT-X-MEDIA-SEQUENCE:8", "#EXTINF:4,", "a.ts", "#EXTINF:4,", "b.ts")
		assertEquals(null, lastSequence(lines))
		val last = lastSequence(lines + "#EXT-X-ENDLIST")
		assertEquals(9L, last)
		assertFalse(MpvSign.PieceLost(8L, 0).isLast(last))
		assertTrue(MpvSign.PieceLost(9L, 0).isLast(last))
		assertFalse(MpvSign.PieceLost(9L, 1).isLast(last))
	}

	@Test
	fun anEmptyPlaylistIsKept() {
		signs.take(DEMUXER, "hls: Empty segment [http://films.test/media.m3u8]")

		assertTrue(signs.isPlaylistEmpty)
	}

	@Test
	fun anUnavailableServerGetsTheLineDeadline() {
		signs.take(FFMPEG, "http: HTTP error 503 Service Unavailable")
		assertTrue(signs.isLineAway)
	}

	@Test
	fun aConnectionThatIsRefusedIsTheLineAwayUntilDataComes() {
		signs.take(FFMPEG, "http: HTTP error 404 File not found")
		assertFalse(signs.isLineAway)

		signs.take(FFMPEG, "tcp: Connection to tcp://127.0.0.1:8766 failed: Connection refused")
		assertTrue(signs.isLineAway)

		signs.dataCameBack()
		assertFalse(signs.isLineAway)
	}

	@Test
	fun aRefusedCertificateStopsButALostConnectionCanReturn() {
		val certificate = causeOfMpvLog(FFMPEG, "tls: Creating security context failed (0x80090325)")
		val offline = causeOfMpvLog(FFMPEG, "tcp: Failed to resolve hostname films.invalid")
		assertFalse(failedOpen(certificate).mayResume)
		assertTrue(failedOpen(certificate).isFinal)
		assertTrue(failedOpen(offline).mayResume)
	}

	private fun failedOpen(cause: MpvLogCause?): EngineFailure = mpvFailure("loading failed", -13, cause)

	@Test
	fun aRefusedViewerIsFinal() {
		val refused = causeOfMpvLog(FFMPEG, "http: HTTP error 403 Forbidden")
		val missing = causeOfMpvLog(FFMPEG, "http: HTTP error 404 Not Found")

		assertTrue(failedOpen(refused).isFinal)
		assertFalse(failedOpen(missing).isFinal)
	}
}
