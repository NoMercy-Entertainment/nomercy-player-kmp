// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.PlaylistErrorPayload
import tv.nomercy.player.core.events.PluginFailedPayload
import tv.nomercy.player.core.events.PreloadErrorPayload
import tv.nomercy.player.core.events.StreamError
import tv.nomercy.player.core.media.PlaylistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val SIGNED: String =
	"https://jan:geheim@example.com/film.mp4?token=eyJhbGciOi&signature=abc123#access_token=zzz"

private val SECRETS: List<String> = listOf("jan:", "geheim", "eyJhbGciOi", "abc123", "zzz", "Kx9.secret")

/** No error leaves the player with an address that signs somebody in. */
class RedactionTest {
	@Test
	fun playlistAndPluginErrorsDropCredentials() {
		val error = IllegalStateException(SIGNED)
		assertClean(cleanedEvent(PlaylistErrorPayload(SIGNED, error, "failure")).toString())
		assertClean(cleanedEvent(PluginFailedPayload("example", error)).toString())
	}

	private fun assertClean(text: String) {
		SECRETS.forEach { secret -> assertFalse(secret in text, "$secret in $text") }
	}

	@Test
	fun noErrorCarriesWhatSignsSomebodyIn() {
		val error =
			PlayerError(
				code = CoreErrorCodes.LOAD_FAILED,
				scope = ErrorScope.core(),
				message = "Could not load $SIGNED with Authorization: Bearer Kx9.secret",
				context = mapOf("url" to SIGNED, "tried" to listOf(SIGNED), "request" to mapOf("url" to SIGNED)),
			)

		assertClean("${error.message} ${error.context}")
	}

	@Test
	fun theAddressItselfStaysSoThatItCanBeFound() {
		val error = PlayerError(CoreErrorCodes.LOAD_FAILED, ErrorScope.core(), message = "Could not load $SIGNED now")

		assertEquals("Could not load https://example.com/film.mp4?*** now", error.message)
	}

	@Test
	fun anEventBuiltByHandIsCleanedWhenItIsSent() {
		val player = ComposedPlayer()
		val heard: MutableList<PlayerErrorEvent> = mutableListOf()
		player.on(CoreEvents.Error) { heard += it }

		player.emit(
			CoreEvents.Error,
			PlayerErrorEvent(
				code = CoreErrorCodes.LOAD_FAILED,
				message = "Could not load $SIGNED",
				severity = Severity.ERROR,
				scope = ErrorScope.core(),
				context = mapOf("url" to SIGNED),
			),
		)

		assertClean("${heard.single().message} ${heard.single().context}")
	}

	@Test
	fun theWordsOfAFailedPreloadAndOfAStreamAreCleanedToo() {
		val player = ComposedPlayer()
		val heard: MutableList<String> = mutableListOf()
		player.on(CoreEvents.PreloadError) { heard += it.error.toString() }
		player.on(CoreEvents.StreamError) { heard += it.details }

		player.emit(CoreEvents.PreloadError, PreloadErrorPayload(Film, "Could not fetch $SIGNED"))
		player.emit(CoreEvents.StreamError, StreamError(details = "bad segment $SIGNED", fatal = false))

		assertEquals(2, heard.size)
		assertClean(heard.joinToString())
	}

	private object Film : PlaylistItem {
		override val id: String = "film"
		override val url: String = ""
		override val title: String? = null
	}
}
