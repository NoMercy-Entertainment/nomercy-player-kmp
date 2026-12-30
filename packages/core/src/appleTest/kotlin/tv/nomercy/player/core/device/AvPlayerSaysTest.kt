// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVMediaTypeAudio
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNotConnectedToInternet
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.core.ports.emptyPlaylistFailure
import tv.nomercy.player.scenarios.Engine
import tv.nomercy.player.scenarios.Fact
import tv.nomercy.player.scenarios.Said
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CORE_MEDIA = "CoreMediaErrorDomain"

/**
 * The real mapping of the Apple engine yields what the scripted engine of the
 * scenarios says. The CoreMedia numbers are AVPlayer's for an HLS stream; a
 * device run is what proves AVPlayer raises them.
 */
class AvPlayerSaysTest {
	private fun assertSays(
		fact: Fact,
		error: AppleError,
	): Unit = assertSays(fact, appleFailure(error))

	private fun assertSays(
		fact: Fact,
		failure: EngineFailure,
	) {
		val said: Said = Engine.AVPLAYER.says.getValue(fact)
		assertEquals(
			listOf(said.word, said.status, said.reason, said.part),
			listOf(failure.code, failure.httpStatus, failure.reason, failure.facts?.part ?: failure.part),
		)
	}

	@Test
	fun aRefusedPlaylist() {
		assertSays(Fact("playlist", status = 403), AppleError(CORE_MEDIA, -12660L, httpStatus = 403))
	}

	// The backend reads the playlist itself and never gives an empty one to AVPlayer.
	@Test
	fun aPlaylistWithoutPieces() {
		assertSays(Fact("empty_playlist"), emptyPlaylistFailure())
	}

	@Test
	fun aMissingPiece() {
		assertSays(Fact("piece", status = 404), AppleError(CORE_MEDIA, -12938L, httpStatus = 404))
	}

	@Test
	fun aLineThatStaysDown() {
		assertSays(Fact("piece"), AppleError(NSURLErrorDomain, NSURLErrorNotConnectedToInternet))
	}

	@Test
	fun aPictureDecoderNamedByTheEngineMatchesThePictureScenario() {
		assertSays(Fact("picture"), AppleError(AVFoundationErrorDomain, AVErrorDecodeFailed, text = "video decoder"))
	}

	@Test
	fun aSoundDecodeFailureKeepsThePlatformAnswerAndIdentifiesSound() {
		val sound = Engine.AVPLAYER.says.getValue(Fact("sound"))
		val error = AppleError(AVFoundationErrorDomain, AVErrorDecodeFailed, mediaType = AVMediaTypeAudio)
		val failure = appleFailure(error)
		assertEquals(
			listOf(sound.word, sound.status, sound.reason, Part.SOUND_DECODER),
			listOf(failure.code, failure.httpStatus, failure.reason, failure.facts?.part),
		)
	}
}
