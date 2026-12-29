// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import platform.AVFoundation.AVErrorContentIsNotAuthorized
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVErrorDecoderNotFound
import platform.AVFoundation.AVErrorDecoderTemporarilyUnavailable
import platform.AVFoundation.AVErrorFileFormatNotRecognized
import platform.AVFoundation.AVErrorMediaServicesWereReset
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVPlayer
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNotConnectedToInternet
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.ports.AVSeenPicture
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.VisibilityMonitor
import tv.nomercy.player.core.ports.seenFrame
import kotlin.test.Test
import kotlin.test.assertEquals

private const val FRAMES_PER_SECOND = 24.0
private const val SECOND_MS = 1_000L

private fun look(
	seconds: Double,
	dropped: Int? = 0,
	isObscured: Boolean = false,
): ApplePlaybackLook = ApplePlaybackLook(seconds, true, 30.0, dropped, FRAMES_PER_SECOND, isObscured)

private class Heard {
	val events: MutableList<Pair<String, Any>> = mutableListOf()
	var pauses: Int = 0
	val watching = AppleWatching({ event, payload -> events += event to payload }, { pauses++ })

	val measured: List<ReasonCode> get() = events.mapNotNull { (it.second as? MeasuredFailure)?.reason }
	val failures: List<EngineFailure> get() = events.mapNotNull { it.second as? EngineFailure }
}

class AppleWatchingTest {
	@Test
	fun aClockThatStandsStillWithDataAheadIsADecodeFailure() {
		val heard = Heard()

		(0..12).forEach { second -> heard.watching.take(look(seconds = 4.0), second * SECOND_MS) }

		assertEquals(listOf(ReasonCode.MEASURED_DECODE_ERROR), heard.measured)
		assertEquals(CanonicalBackendEvent.SOURCE_MEASURED, heard.events.single().first)
	}

	@Test
	fun manyDroppedFramesAreToldOneTime() {
		val heard = Heard()

		(0..20).forEach { second ->
			heard.watching.take(look(seconds = second.toDouble(), dropped = second * 10), second * SECOND_MS)
		}

		assertEquals(listOf(ReasonCode.MEASURED_DROPPED_FRAMES), heard.measured)
	}

	@Test
	fun framesNobodyCountsAreNotJudged() {
		val heard = Heard()

		(0..20).forEach { second ->
			heard.watching.take(look(seconds = second.toDouble(), dropped = null), second * SECOND_MS)
		}

		assertEquals(emptyList(), heard.measured)
	}

	@Test
	fun aPictureThatNeverCameIsToldAsBlack() {
		val heard = Heard()

		(0..20).forEach { second ->
			val seen = look(seconds = second.toDouble()).copy(hasPicture = false)
			heard.watching.take(seen, second * SECOND_MS)
		}

		assertEquals(listOf(ReasonCode.MEASURED_BLACK_PICTURE), heard.measured)
	}

	@Test
	fun aPictureNobodyLooksAtIsNotCalledBlack() {
		val heard = Heard()
		val blank = { second: Int -> look(seconds = second.toDouble()).copy(hasPicture = false) }

		(0..20).forEach { second ->
			heard.watching.take(blank(second).copy(isHidden = true), second * SECOND_MS)
		}
		// Back in front: the look starts again, so the first empty answers prove nothing.
		(21..22).forEach { second -> heard.watching.take(blank(second), second * SECOND_MS) }

		assertEquals(emptyList(), heard.measured)
	}

	@Test
	fun aFilmThatStartsPausedIsNotCalledBlack() {
		val heard = Heard()

		(0..30).forEach { second ->
			val paused = look(seconds = 0.0).copy(isPlaying = false, hasPicture = false)
			heard.watching.take(paused, second * SECOND_MS)
		}

		assertEquals(emptyList(), heard.measured)
	}

	@Test
	fun aSlowFirstFrameIsNotCalledBlack() {
		val heard = Heard()

		// Eight seconds before the clock moves, then the picture comes three seconds in.
		(0..30).forEach { second ->
			val position: Double = maxOf(second - 8, 0).toDouble()
			heard.watching.take(look(position).copy(hasPicture = position >= 3.0), second * SECOND_MS)
		}

		assertEquals(emptyList(), heard.measured)
	}

	@Test
	fun aPictureOnAnotherScreenOrProtectedIsNotKnown() {
		var asked = 0
		val blank = {
			asked++
			false
		}

		assertEquals(null, seenFrame(isProtected = false, isElsewhere = true, hasVideo = true, blank))
		assertEquals(null, seenFrame(isProtected = true, isElsewhere = false, hasVideo = true, blank))
		assertEquals(null, seenFrame(isProtected = false, isElsewhere = false, hasVideo = false, blank))
		assertEquals(0, asked)
		assertEquals(false, seenFrame(isProtected = false, isElsewhere = false, hasVideo = true, blank))
	}

	@Test
	fun anAppInTheBackgroundMarksTheLookHidden() {
		var tell: (Boolean) -> Unit = {}
		val visibility =
			object : VisibilityMonitor {
				override fun isVisible(): Boolean = true

				override fun subscribe(fn: (Boolean) -> Unit): Subscription {
					tell = fn
					return Subscription {}
				}
			}
		val seen = AVSeenPicture(visibility)
		val player = AVPlayer()

		tell(false)
		assertEquals(true, seen.seen(look(seconds = 1.0), player).isHidden)
		tell(true)
		assertEquals(false, seen.seen(look(seconds = 1.0), player).isHidden)
	}

	@Test
	fun anOutputWithoutProtectionStopsThePlayerOneTime() {
		val heard = Heard()

		(0..3).forEach { second ->
			heard.watching.take(look(second.toDouble(), isObscured = true), second * SECOND_MS)
		}

		assertEquals(1, heard.pauses)
		assertEquals(ReasonCode.SCREEN_HDCP_MISSING, heard.failures.single().reason)
		assertEquals(CanonicalBackendEvent.ERROR, heard.events.single().first)
	}

	@Test
	fun aResetOfTheMediaServicesIsAFailureOfTheEngine() {
		val heard = Heard()

		heard.watching.mediaServicesReset()

		assertEquals(ReasonCode.ENGINE_FAILED, heard.failures.single().reason)
	}

	@Test
	fun theErrorsOfAvFoundationHaveOurReasons() {
		val reasons: List<ReasonCode> =
			listOf(
				AVErrorDecodeFailed,
				AVErrorDecoderNotFound,
				AVErrorDecoderTemporarilyUnavailable,
				AVErrorFileFormatNotRecognized,
				AVErrorContentIsNotAuthorized,
				AVErrorMediaServicesWereReset,
				1L,
			).map { code ->
				val error = AppleError(AVFoundationErrorDomain, code, text = "video decoder")
				requireNotNull(appleFailure(error).reason)
			}

		assertEquals(
			listOf(
				ReasonCode.MEASURED_DECODE_ERROR,
				ReasonCode.VIDEO_CODEC_MISSING,
				ReasonCode.DECODERS_IN_USE,
				ReasonCode.CONTAINER_UNSUPPORTED,
				ReasonCode.SOURCE_PROTECTED,
				ReasonCode.ENGINE_FAILED,
				ReasonCode.UNEXPLAINED_ERROR,
			),
			reasons,
		)
	}

	@Test
	fun anAnswerOfTheServerGoesBeforeTheErrorCode() {
		val failure: EngineFailure = appleFailure(AppleError(AVFoundationErrorDomain, 1L, httpStatus = 404))

		assertEquals(404, failure.httpStatus)
		assertEquals(ReasonCode.SOURCE_MISSING, failure.reason)
	}

	@Test
	fun aLineThatIsGoneIsNotAFaultOfTheFile() {
		val failure: EngineFailure =
			appleFailure(AppleError(NSURLErrorDomain, NSURLErrorNotConnectedToInternet))

		assertEquals(ReasonCode.NETWORK_UNREACHABLE, failure.reason)
	}
}
