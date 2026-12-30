// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVFoundationErrorDomain
import platform.Foundation.NSURLErrorDomain
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.appleFailure
import tv.nomercy.player.core.events.StreamLevelSwitchedPayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal val SKIPPED = AppleLogEntry("CoreMediaErrorDomain", -12938, "HTTP 404: File not found")
private val GONE = AppleLogEntry("CoreMediaErrorDomain", -12668, "HTTP 410")
private val UNREACHED = AppleLogEntry(NSURLErrorDomain, -1004, "Could not connect to the server.")

/** The entries are what AVPlayer logged for the testbed's fault sources. */
class AppleSignsTest {
	private val signs = AppleSigns()

	@Test
	fun aMissingPieceInTheLastErrorCommentNamesTheSource() {
		val failure = appleFailure(appleError(null, logged = SKIPPED))
		assertEquals(404, failure.httpStatus)
		assertEquals(ReasonCode.SOURCE_MISSING, failure.reason)
	}

	@Test
	fun unknownOrMixedTracksDoNotProveASoundFailure() {
		assertFalse(onlySoundTrack(1, 1))
		assertFalse(onlySoundTrack(0, 0))
	}

	@Test
	fun eachNewCurrentRenditionUsesTheOnlyVisibleIndex() {
		val bus = StringEventBus()
		val playing = PlayingLevel(bus)
		val heard = mutableListOf<Any?>()
		bus.on(CanonicalBackendEvent.LEVEL_SWITCHED) { heard += it }
		val first = QualityLevel(720, 0, "unknown")
		playing.seen(listOf(first), 0)
		playing.seen(listOf(first.copy(bitrate = 900_000)), 0)
		playing.seen(listOf(first.copy(height = 1080)), 0)
		assertEquals(
			listOf<Any?>(StreamLevelSwitchedPayload(0.0, "720p"), StreamLevelSwitchedPayload(0.0, "1080p")),
			heard,
		)
	}

	@Test
	fun onlyAFinishedTitleThatShrankAfterRefusalsFailsAtItsEnd() {
		signs.length(60.0)
		signs.length(54.0)
		assertFalse(signs.missingEnd(54.0))
		signs.lostPieces(listOf(SKIPPED, GONE))
		assertTrue(signs.missingEnd(54.0))
		assertFalse(signs.missingEnd(60.0))

		signs.restart()
		signs.length(60.0)
		assertFalse(signs.missingEnd(54.0))
	}

	@Test
	fun liveAndGrowingItemsCanChangeLengthWithoutLosingTheirEnd() {
		signs.restart(isGrowing = true)
		signs.length(60.0)
		signs.lostPieces(listOf(SKIPPED))
		signs.length(54.0)
		assertFalse(signs.missingEnd(54.0))
	}

	@Test
	fun aDecodeErrorWarnsOnceWhenPlaybackContinues() {
		val entry = AppleLogEntry(AVFoundationErrorDomain, AVErrorDecodeFailed, "audio decoder")
		val log = listOf(SKIPPED, entry)
		assertEquals(null, signs.damage(log, 12.0, false))
		assertEquals(null, signs.damage(log, 12.0, false))
		assertEquals(Damage(12.0, Part.SOUND_DECODER), signs.damage(log, 12.25, false))
		assertEquals(null, signs.damage(log, 12.5, false))
	}

	@Test
	fun videoToolboxBadDataNamesThePictureOnlyInItsOwnDomain() {
		val entry = AppleLogEntry("NSOSStatusErrorDomain", -12909, null)
		val log = listOf(entry.copy(domain = NSURLErrorDomain))
		assertEquals(null, signs.damage(log, 1.0, false))
		assertEquals(null, signs.damage(log + entry, 2.0, false))
		assertEquals(Damage(2.0, Part.VIDEO_DECODER), signs.damage(log + entry, 3.0, false))
	}

	@Test
	fun anOrdinaryJumpDoesNotProveDamage() {
		assertEquals(null, signs.damage(listOf(UNREACHED), 2.0, false))
		assertEquals(null, signs.damage(listOf(UNREACHED), 42.0, false))
	}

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
	fun anUntrustedServerCertificateCannotResume() {
		val failure = appleFailure(AppleError(NSURLErrorDomain, -1202))
		assertTrue(failure.isFinal)
		assertFalse(failure.mayResume)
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
