// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.PlaybackException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceOutageTest {
	@Test
	fun onlyAnExplicitBoundedWaitOnABusyServerReplacesTheNormalDelay() {
		val headers = mapOf("retry-after" to listOf("3"))
		assertEquals(3_000L, SourceOutage.retryAfterMs(503, headers))
		assertNull(SourceOutage.retryAfterMs(502, headers))
		assertNull(SourceOutage.retryAfterMs(503, emptyMap()))
		listOf("-1", "unknown", Long.MAX_VALUE.toString()).forEach { invalid ->
			assertNull(SourceOutage.retryAfterMs(503, mapOf("Retry-After" to listOf(invalid))))
		}
	}

	@Test
	fun `a restarting server's bad status is transient`() {
		assertTrue(SourceOutage.isTransient(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
		assertTrue(SourceOutage.isTransient(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
		assertTrue(SourceOutage.isTransient(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
	}

	@Test
	fun `a live server's 5xx is a fault and the origin-down statuses are not`() {
		listOf(500, 501, 505, 519, 531, 599).forEach { assertTrue(SourceOutage.isServerFaultStatus(it), "$it") }
		listOf(
			502,
			503,
			504,
			520,
			525,
			530,
			404,
			401,
			200,
		).forEach { assertFalse(SourceOutage.isServerFaultStatus(it), "$it") }
	}

	@Test
	fun `a missing item skips and a 401 or a live fault ends the load at once`() {
		assertTrue(SourceOutage.isMediaAbsentStatus(404))
		assertTrue(SourceOutage.isMediaAbsentStatus(410))
		assertTrue(SourceOutage.endsLoadAtOnce(401, loading = true))
		assertTrue(SourceOutage.endsLoadAtOnce(500, loading = true))
		assertFalse(SourceOutage.endsLoadAtOnce(404, loading = true))
		assertFalse(SourceOutage.endsLoadAtOnce(503, loading = true))
		assertFalse(SourceOutage.endsLoadAtOnce(524, loading = true))
		assertFalse(SourceOutage.endsLoadAtOnce(401, loading = false))
		assertFalse(SourceOutage.endsLoadAtOnce(500, loading = false))
	}

	@Test
	fun `a 401 is left to the sign-in, not to the reconnect ladder`() {
		val code: Int = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

		assertEquals(SourceOutage.NO_RETRIES, SourceOutage.retryLimitFor(code, 401, sawConnectionFailure = false))
		assertEquals(SourceOutage.NO_RETRIES, SourceOutage.retryLimitFor(code, 401, sawConnectionFailure = true))
	}

	@Test
	fun `a broken decode is not an outage`() {
		assertFalse(SourceOutage.isTransient(PlaybackException.ERROR_CODE_DECODING_FAILED))
		assertFalse(SourceOutage.isTransient(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
	}

	@Test
	fun `cloudflared's 5xx earns the full ladder with no connection failure in front of it`() {
		assertTrue(SourceOutage.isOriginDownStatus(530))
		assertTrue(SourceOutage.isOriginDownStatus(502))
		assertFalse(SourceOutage.isOriginDownStatus(404))

		assertEquals(
			SourceOutage.BACKOFF_MS.size,
			SourceOutage.retryLimitFor(
				PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
				httpStatus = 530,
				sawConnectionFailure = false,
			),
		)
	}

	@Test
	fun `a cold 404 does not retry at all, the same 404 after a refused connection rides the outage out`() {
		// Was five rungs — thirty seconds of spinner on an episode that was
		// never encoded, ending in a message that told the viewer nothing they
		// could act on. The server answered definitively the first time.
		assertEquals(
			SourceOutage.NO_RETRIES,
			SourceOutage.retryLimitFor(
				PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
				httpStatus = 404,
				sawConnectionFailure = false,
			),
		)
		assertEquals(
			SourceOutage.BACKOFF_MS.size,
			SourceOutage.retryLimitFor(
				PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
				httpStatus = 404,
				sawConnectionFailure = true,
			),
		)
	}

	// The status read out of a real InvalidResponseCodeException needs a DataSpec,
	// and building one calls Uri.parse — stubbed to throw on a host JVM. That half
	// lives in SourceOutageDeviceTest; this is the "no response anywhere" half,
	// which is what decides whether a 530 gets the full ladder or five rungs.
	@Test
	fun `a failure carrying no http response reads as status zero`() {
		assertEquals(0, SourceOutage.httpStatusOf(IllegalStateException("nothing http here")))
		assertEquals(0, SourceOutage.httpStatusOf(null))
	}

	@Test
	fun `the ladder's length is the give-up budget`() {
		assertEquals(105_000L, SourceOutage.budgetMs())
	}

	@Test
	fun `404 and 410 are the server saying the media is absent`() {
		assertTrue(SourceOutage.isMediaAbsentStatus(404))
		assertTrue(SourceOutage.isMediaAbsentStatus(410))
	}

	@Test
	fun `a failure that names what the server said has the contract's code`() {
		assertEquals("core:stream/media-absent", SourceOutage.failureCode(404, announcedCanPlay = true))
		assertEquals("core:auth/unauthenticated", SourceOutage.failureCode(401, announcedCanPlay = false))
		assertEquals("core:stream/server-error", SourceOutage.failureCode(500, announcedCanPlay = false))
		assertNull(SourceOutage.failureCode(500, announcedCanPlay = true))
		assertNull(SourceOutage.failureCode(503, announcedCanPlay = false))
	}

	@Test
	fun `a status that is not a definite absence is not treated as one`() {
		// 403 and 401 are about who is asking, not whether the file exists, and
		// 500 is the server failing rather than answering. Folding any of them
		// into "absent" would end a session that a retry or a re-auth fixes.
		listOf(0, 401, 403, 408, 429, 500, 502, 503, 504, 520, 530).forEach { status ->
			assertFalse(SourceOutage.isMediaAbsentStatus(status), "$status must not read as an absent file")
		}
	}

	@Test
	fun `an outage status still gets the whole ladder while an absent file gets none`() {
		// The two verdicts must not collapse into each other: a restarting
		// server and a missing episode both arrive as a bad HTTP status, and
		// one of them is worth waiting for.
		val absent: Int =
			SourceOutage.retryLimitFor(
				PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
				httpStatus = 404,
				sawConnectionFailure = false,
			)
		val originDown: Int =
			SourceOutage.retryLimitFor(
				PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
				httpStatus = 503,
				sawConnectionFailure = false,
			)

		assertEquals(SourceOutage.NO_RETRIES, absent)
		assertEquals(SourceOutage.BACKOFF_MS.size, originDown)
	}

	@Test
	fun `a 403 ends at once without being read as a missing file`() {
		// Waiting does not change who may ask. It ends as access denied, and is
		// still no absent file, so nothing is skipped.
		assertEquals(
			SourceOutage.NO_RETRIES,
			SourceOutage.retryLimitFor(
				PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
				httpStatus = 403,
				sawConnectionFailure = false,
			),
		)
	}
}
