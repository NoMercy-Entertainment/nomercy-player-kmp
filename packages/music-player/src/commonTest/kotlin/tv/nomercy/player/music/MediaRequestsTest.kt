// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AuthConfig
import tv.nomercy.player.core.ports.AuthHeaderValue
import tv.nomercy.player.testing.FakeAudioBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MEDIA_BASE = "https://example.com/audio"
private val firstTrack = Track("first", "$MEDIA_BASE/first.mp3")
private val fadeTarget = Track("second", "/second.mp3")

private class FadeRequests : FakeAudioBackend() {
	val secondaryHeaders = mutableListOf<Map<String, String>>()

	override suspend fun loadSecondary(
		url: String,
		headers: Map<String, String>,
	) {
		secondaryHeaders += headers
		loadSecondary(url)
	}
}

@OptIn(ExperimentalCoroutinesApi::class)
class MediaRequestsTest {
	private suspend fun TestScope.playing(
		backend: FadeRequests,
		auth: AuthConfig? = null,
	): NMMusicPlayer {
		val player = NMMusicPlayer(backend, backend, scope = backgroundScope)
		player.setup(PlayerConfig(baseUrl = MEDIA_BASE, auth = auth))
		player.configureCrossfade(3.0)
		player.queue(listOf(firstTrack, fadeTarget))
		player.play()
		runCurrent()
		return player
	}

	// sound-queue/fade-relative-url-not-resolved
	@Test
	fun theFadeOpensTheRelativeTrackUnderTheMediaBase() =
		runTest {
			val backend = FadeRequests()
			val player = playing(backend)
			assertTrue(player.crossfadeTo(fadeTarget))
			assertEquals(listOf("$MEDIA_BASE/second.mp3"), backend.secondaryLoads)
		}

	// sound-queue/fade-second-load-unauthorized
	@Test
	fun bothAudioSlotsReceiveTheSameMediaCredentials() =
		runTest {
			val backend = FadeRequests()
			val auth = AuthConfig(bearerToken = AuthHeaderValue.Literal("placeholder"), mediaOrigins = { listOf(MEDIA_BASE) })
			val player = playing(backend, auth)
			val target = fadeTarget.copy(url = "$MEDIA_BASE/second.mp3")
			assertTrue(player.crossfadeTo(target))
			assertEquals(listOf(target.url), backend.secondaryLoads)
			val headers = backend.loadedOptions.first().headers
			assertEquals("Bearer placeholder", headers["Authorization"])
			assertEquals(headers, backend.secondaryHeaders.single())
		}
}
