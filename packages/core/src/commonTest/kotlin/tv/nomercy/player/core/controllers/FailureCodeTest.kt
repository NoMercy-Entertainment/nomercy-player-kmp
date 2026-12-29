// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.EngineFailure
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

private data class Source(
	override val url: String,
	override val id: String = "source",
	override val title: String? = null,
) : PlaylistItem

private const val PLAYLIST = "https://example.com/film.m3u8?key=1"
private const val FILE = "https://example.com/film.mp4"

/** The code of an engine failure that names none is the one the web gives for the same fault. */
class FailureCodeTest {
	private val engine = FakeVideoBackend()

	private suspend fun TestScope.codeOf(
		reason: ReasonCode,
		status: Int = 0,
		url: String = PLAYLIST,
		played: Boolean = false,
	): String {
		val player = ComposedPlayer(backend = engine, video = engine, scope = backgroundScope)
		val codes: MutableList<String> = mutableListOf()
		player.on(CoreEvents.Error) { codes += it.code }
		player.setup(PlayerConfig())
		player.load(Source(url))
		player.transport.play()
		if (played) {
			engine.fire(CanonicalBackendEvent.CAN_PLAY)
			engine.fire(CanonicalBackendEvent.PLAYING)
		}
		val failure = EngineFailure("ERROR_CODE_IO", status, reason)
		failure.isFinal = true
		engine.fire(CanonicalBackendEvent.ERROR, failure)
		runCurrent()
		return codes.single()
	}

	@Test
	fun aRefusedViewerIsForbidden() =
		runTest {
			assertEquals("core:auth/forbidden", codeOf(ReasonCode.ACCESS_DENIED, status = 403))
		}

	@Test
	fun aServerThatAnswersWrongIsAServerError() =
		runTest {
			assertEquals("core:stream/server-error", codeOf(ReasonCode.SERVER_ERROR))
		}

	@Test
	fun aPlaylistThatNeverArrivedIsAPlaylistFailure() =
		runTest {
			assertEquals("core:stream/playlist", codeOf(ReasonCode.NETWORK_UNREACHABLE))
		}

	@Test
	fun aLineThatDiesDuringPlaybackIsStalled() =
		runTest {
			assertEquals("core:network/stalled", codeOf(ReasonCode.NETWORK_UNREACHABLE, played = true))
		}

	@Test
	fun aCutOffFileHasTheWholeDecodeCode() =
		runTest {
			val code = codeOf(ReasonCode.SOURCE_CORRUPT, url = FILE, played = true)

			assertEquals("core:media/decode-fatal-all", code)
		}

	// Shipped in 0.3.7, so apps can match on it.
	@Test
	fun aFailureNobodyCanNameKeepsTheOldString() =
		runTest {
			assertEquals("media/decode-fatal-all", codeOf(ReasonCode.UNEXPLAINED_ERROR))
		}

	@Test
	fun aFileThatNeverArrivedKeepsTheOldStringToo() =
		runTest {
			assertEquals("media/decode-fatal-all", codeOf(ReasonCode.NETWORK_UNREACHABLE, url = FILE))
		}
}
