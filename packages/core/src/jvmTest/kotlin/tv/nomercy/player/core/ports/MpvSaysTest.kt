// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.scenarios.Engine
import tv.nomercy.player.scenarios.Fact
import tv.nomercy.player.scenarios.Said
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val NOT_LOADED = "loading failed"
private const val LOADING_FAILED = -13
private const val DAMAGED_CLIP_LINES = 21

/** The real mapping of mpv yields what the scripted engine of the scenarios says. */
class MpvSaysTest {
	private fun assertSays(
		fact: Fact,
		error: Int,
		line: String?,
	) {
		val cause: MpvLogCause? = line?.let { causeOfMpvLog("ffmpeg", it) }
		assertSays(fact, mpvFailure(NOT_LOADED, error, cause))
	}

	private fun assertSays(
		fact: Fact,
		failure: EngineFailure,
	) {
		val said: Said = Engine.MPV.says.getValue(fact)
		assertEquals(
			listOf(said.word, said.status, said.reason, said.part),
			listOf(failure.code, failure.httpStatus, failure.reason, failure.part),
		)
	}

	@Test
	fun aRefusedPlaylist() {
		assertSays(Fact("playlist", status = 403), LOADING_FAILED, "http: HTTP error 403 Forbidden")
	}

	// The backend reads the playlist itself and never gives an empty one to mpv.
	@Test
	fun aPlaylistWithoutPieces() {
		assertSays(Fact("empty_playlist"), emptyPlaylistFailure())
	}

	@Test
	fun aMissingPiece() {
		assertSays(Fact("piece", status = 404), LOADING_FAILED, "http: HTTP error 404 Not Found")
	}

	@Test
	fun aLineThatStaysDown() {
		assertSays(Fact("piece"), LOADING_FAILED, "tcp: Failed to resolve hostname media.example.com")
	}

	// The line as libmpv wrote it for a damaged H.264 clip that then played on to its end.
	@Test
	fun aDamagedPictureIsToldAndPlayedOver() {
		val signs = MpvSigns()
		val told: List<MpvSign> =
			List(DAMAGED_CLIP_LINES) { signs.take("ffmpeg", "NULL: non-existing PPS 2 referenced") }.filterNotNull()
		val said: Said = Engine.MPV.says.getValue(Fact("picture"))

		assertEquals(listOf<MpvSign>(MpvSign.Damaged(requireNotNull(said.part))), told)
		assertTrue(said.isPlayedOver)
	}

	@Test
	fun mpvSaysNothingAboutASoundDecoder() {
		assertNull(Engine.MPV.says[Fact("sound")])
	}
}
