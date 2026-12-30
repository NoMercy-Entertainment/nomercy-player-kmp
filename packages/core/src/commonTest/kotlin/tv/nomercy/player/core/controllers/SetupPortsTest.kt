// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.cues.CueSettings
import tv.nomercy.player.core.cues.parseVttSubtitles
import tv.nomercy.player.core.i18n.DefaultTranslator
import tv.nomercy.player.core.i18n.DefaultTranslatorOptions
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AuthConfig
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.RealtimeFactoryOptions
import tv.nomercy.player.core.ports.ShuffleStrategy
import tv.nomercy.player.core.ports.UrlCategory
import tv.nomercy.player.testing.FakeRealtimeChannel
import tv.nomercy.player.testing.FakeStorage
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SetupPortsTest {
	private val player = ComposedPlayer(storage = FakeStorage())
	private val defaults = PlayerConfig()

	@Test
	fun cueOptionsMatchParsedSubtitlePositioning() {
		val track = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000 align:start line:10% size:75%\nHello"
		val expected = CueSettings(alignment = "start", linePosition = 10, size = 75)
		assertEquals(expected, parseVttSubtitles(track).single().settings)
	}

	@Test
	fun authSignsTheResolvedRequestIncludingCallerHeaders() =
		runTest {
			assertNull(AuthConfig().signRequest)
			val auth =
				AuthConfig(
					transformUrl = { url -> "$url/part" },
					signRequest = { url, request -> request.copy(headers = request.headers + ("X-Path" to url)) },
				)
			player.setup(PlayerConfig(auth = auth, fetch = { _, request -> FetchResponse(200, request.headers) }))
			val headers = mapOf("X-Part" to "start")
			val url = "https://example.com/media"
			assertEquals(headers + ("X-Path" to "$url/part"), player.fetch(url, FetchOptions(headers = headers)).headers)
			player.dispose()
		}

	@Test
	fun theTranslatorOptionsCanSupplyTheLanguageMatcher() {
		val settings = DefaultTranslatorOptions(language = "de", languageMatcher = { listOf("fr") })
		val translator = DefaultTranslator(settings)
		translator.addTranslations(mapOf("fr" to mapOf("next" to "Suite")))
		assertEquals("Suite", translator.t("next", emptyMap()))
	}

	@Test
	fun timestampsFollowTheSharedClock() =
		runTest {
			assertNull(defaults.clockSource)
			var stamp = 100L
			player.setup(PlayerConfig(clockSource = { stamp }))
			assertEquals(stamp, player.now())
			stamp += 23
			assertEquals(stamp, player.now())
			player.dispose()
		}

	@Test
	fun shuffleUsesTheConfiguredOrder() =
		runTest {
			assertNull(defaults.shuffleStrategy)
			val reverse =
				object : ShuffleStrategy {
					override fun <T : PlaylistItem> order(
						items: List<T>,
						currentIndex: Int,
					): List<T> = items.reversed()
				}
			val items = listOf(TestItem("start"), TestItem("end"))
			player.setup(PlayerConfig(shuffleStrategy = reverse, playlist = items))
			player.queueShuffle()
			assertEquals(items.reversed(), player.queue())
			player.dispose()
		}

	@Test
	fun relativeMediaUsesTheSetupResolver() =
		runTest {
			assertNull(defaults.urlResolver)
			player.setup(
				PlayerConfig(
					baseUrl = "https://example.com/",
					urlResolver = { path, context -> context.defaultResolve("media/$path") },
				),
			)
			assertEquals("https://example.com/media/intro", player.resolveUrl("intro", UrlCategory.MEDIA).href)
			player.dispose()
		}

	@Test
	fun fetchReturnsTheProvidedTransportResponse() =
		runTest {
			assertNull(defaults.fetch)
			val address = "https://example.com/credits"
			player.setup(PlayerConfig(fetch = { url, _ -> FetchResponse(200, body = url) }))
			assertEquals(address, player.fetch(address, FetchOptions()).body)
			player.dispose()
		}

	@Test
	fun realtimeMessagesReachTheProvidedChannel() =
		runTest {
			assertNull(defaults.websocketFactory)
			assertNull(RealtimeFactoryOptions().factory)
			val channel = FakeRealtimeChannel()
			val alternate = FakeRealtimeChannel()
			player.setup(PlayerConfig(websocketFactory = { _, _ -> channel }))
			val options = RealtimeFactoryOptions(factory = { _, _ -> alternate })
			player.websocket("wss://example.com/session", options).send("alternate")
			player.websocket("wss://example.com/session", RealtimeFactoryOptions()).send("ready")
			assertEquals(listOf("alternate"), alternate.sentText)
			assertEquals(listOf("ready"), channel.sentText)
			player.dispose()
		}

	@Test
	fun setupTranslatorSuppliesThePlayerWords() =
		runTest {
			assertNull(defaults.translator)
			val words = mapOf("fr" to mapOf("start" to "Lecture"))
			val translator = DefaultTranslator(DefaultTranslatorOptions(language = "fr", translations = words))
			player.setup(PlayerConfig(translator = translator))
			assertEquals("Lecture", player.t("start", emptyMap()))
			assertEquals("fr", player.language())
			player.dispose()
		}

	@Test
	fun setupMatcherChoosesTheTranslationBundle() =
		runTest {
			assertNull(defaults.languageMatcher)
			player.addTranslations(mapOf("fr" to mapOf("stop" to "Arrêt")))
			player.setup(PlayerConfig(language = "de", languageMatcher = { listOf("fr") }))
			assertEquals("Arrêt", player.t("stop", emptyMap()))
			player.dispose()
		}
}
