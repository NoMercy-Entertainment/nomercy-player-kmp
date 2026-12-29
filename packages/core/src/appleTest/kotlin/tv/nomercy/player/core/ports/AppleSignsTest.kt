// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import platform.Foundation.NSURLErrorDomain
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.appleFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val SKIPPED = AppleLogEntry("CoreMediaErrorDomain", -12938, "HTTP 404: File not found")
private val GONE = AppleLogEntry("CoreMediaErrorDomain", -12668, "HTTP 410")
private val UNREACHED = AppleLogEntry(NSURLErrorDomain, -1004, "Could not connect to the server.")

/** The entries are what AVPlayer logged for the testbed's fault sources. */
class AppleSignsTest {
	private val signs = AppleSigns()

	@Test
	fun eachNewMissingPieceIsCountedOnce() {
		assertEquals(1, signs.lostPieces(listOf(SKIPPED)))
		assertEquals(0, signs.lostPieces(listOf(SKIPPED)))
		assertEquals(1, signs.lostPieces(listOf(SKIPPED, GONE)))
		assertEquals(0, signs.lostPieces(listOf(SKIPPED, GONE, UNREACHED)))
	}

	@Test
	fun anUnavailableServerGetsTheLineDeadline() {
		assertTrue(signs.isLineAway(listOf(AppleLogEntry(null, 503L, "HTTP 503"))))
	}

	@Test
	fun theLineIsAwayUntilDataArrives() {
		assertFalse(signs.isLineAway(listOf(SKIPPED)))
		assertTrue(signs.isLineAway(listOf(SKIPPED, UNREACHED)))

		signs.dataCameIn(listOf(SKIPPED, UNREACHED))

		assertFalse(signs.isLineAway(listOf(SKIPPED, UNREACHED)))
		assertTrue(signs.isLineAway(listOf(SKIPPED, UNREACHED, UNREACHED)))
	}

	@Test
	fun aRefusedViewerIsFinalAndDenied() {
		val refused = appleFailure(AppleError(NSURLErrorDomain, -1102))
		val missing = appleFailure(AppleError(NSURLErrorDomain, -1100))

		assertTrue(refused.isFinal)
		assertEquals(ReasonCode.ACCESS_DENIED, refused.reason)
		assertFalse(missing.isFinal)
	}
}
