// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVFoundationErrorDomain
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val BROKEN_FRAME = AppleLogEntry(AVFoundationErrorDomain, AVErrorDecodeFailed, null)

class AppleTitleTest {
	@Test
	fun pictureDamageWarnsOnceAfterProgress() = checkWarning("video decoder", Part.VIDEO_DECODER)

	@Test
	fun soundDamageWarnsOnceAfterProgress() = checkWarning("audio decoder", Part.SOUND_DECODER)

	private fun checkWarning(
		comment: String,
		part: Part,
	) {
		val backend = AVPlayerVideoBackend()
		val player = ComposedPlayer(backend = backend)
		val warnings = mutableListOf<PlayerErrorEvent>()
		player.on(CoreEvents.Warning) { warnings += it }
		val log = listOf(BROKEN_FRAME.copy(comment = comment))
		try {
			backend.readSigns(log, 12.0)
			backend.readSigns(log, 12.0)
			assertTrue(warnings.isEmpty())
			backend.readSigns(log, 12.25)
			backend.readSigns(log, 12.5)
			val warning = warnings.single()
			assertEquals("core:media/decode-skip", warning.code)
			assertEquals(part.id, warning.context["part"])
			assertEquals(ReasonCode.MEASURED_DECODE_ERROR, warning.reason)
		} finally {
			runBlocking { player.dispose() }
		}
	}

	// Platform limit: AVPlayerItem.accessLog counts dropped frames without naming a decoder fault.
	@Test
	fun noAppleDecodeSignalInErrorLogOrFailureMeansNoWarningEvenWhenTimeJumps() {
		val signs = AppleSigns()
		assertEquals(null, signs.damage(emptyList(), 1.0, false))
		assertEquals(null, signs.damage(emptyList(), 10.0, false))
	}

	@Test
	fun aLongerTitleEndsAtItsRevisedLength() = checkEnd(72.0, 72.0, false)

	@Test
	fun aFormerEndIsShortAfterAnExtension() = checkEnd(72.0, 60.0, true)

	@Test
	fun aCorrectedShorterTitleEndsAtItsRevisedLength() = checkEnd(54.0, 54.0, false)

	@Test
	fun aTitleShortenedByAMissingPieceNeverSaysPlayedOut() = checkEnd(54.0, 54.0, true, lost = true)

	private fun checkEnd(
		length: Double,
		position: Double,
		missing: Boolean,
		lost: Boolean = false,
	) {
		val backend = AVPlayerVideoBackend()
		val ends = mutableListOf<ReasonCode?>()
		backend.on(CanonicalBackendEvent.ENDED) { ends += null }
		backend.on(CanonicalBackendEvent.ERROR) { ends += assertNotNull(assertIs<EngineFailure>(it).reason) }
		try {
			backend.updateLength(60.0, ready = false)
			backend.updateLength(length, ready = true)
			if (lost) backend.readSigns(listOf(SKIPPED), position)
			backend.finishTitle(position)
			assertEquals(length, backend.duration())
			assertEquals(listOf(if (missing) ReasonCode.SOURCE_MISSING else null), ends)
		} finally {
			backend.release()
		}
	}
}
