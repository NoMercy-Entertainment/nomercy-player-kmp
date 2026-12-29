// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AuthConfig
import tv.nomercy.player.core.ports.AuthHeaderValue
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.Logger
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val TOKEN = "test-token"
private const val OURS = "https://media.example.org"
private const val THEIRS = "https://other.example.org"
private const val AUTHORIZATION = "Authorization"
private const val BEARER = "Bearer $TOKEN"
private const val PLAYLIST = "$OURS/a.m3u8"
private const val ITEMS = "$OURS/items"
private const val CASES = "contract/media-origins.json"
private const val TENANT = "X-Tenant"

/** Where the token of `auth` goes, on the player's own requests and on the media requests. */
class MediaOriginsTest {
	private val sent: MutableList<Pair<String, Map<String, String>>> = mutableListOf()
	private val warnings: MutableList<String> = mutableListOf()
	private val backend = FakeMediaBackend()
	private var answers: MutableList<Int> = mutableListOf()

	private val fetcher =
		Fetcher { url: String, opts: FetchOptions ->
			sent.add(url to opts.headers)
			FetchResponse(status = answers.removeFirstOrNull() ?: 200)
		}

	private val logger =
		object : Logger {
			override fun error(
				message: String,
				vararg args: Any?,
			): Unit = Unit

			override fun warn(
				message: String,
				vararg args: Any?,
			) {
				warnings.add(message)
			}

			override fun info(
				message: String,
				vararg args: Any?,
			): Unit = Unit

			override fun debug(
				message: String,
				vararg args: Any?,
			): Unit = Unit

			override fun child(scope: String): Logger = this
		}

	private suspend fun player(
		auth: AuthConfig,
		base: String? = null,
	): ComposedPlayer {
		val player = ComposedPlayer(backend = backend, logger = logger, fetcher = fetcher)
		player.setup(PlayerConfig(auth = auth, baseUrl = base))
		return player
	}

	private fun bearer(vararg origins: String): AuthConfig =
		AuthConfig(bearerToken = AuthHeaderValue.Literal(TOKEN), mediaOrigins = { origins.toList() })

	private suspend fun ComposedPlayer.loaded(url: String): Map<String, String> {
		load(TestItem(id = url, url = url))
		return backend.loadedOptions.last().headers
	}

	@Test
	fun theCasesAreTheOnesThatWereLocked() {
		val bytes: ByteArray = File(CASES).readBytes()
		val hash: String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

		assertEquals(File("media-origins.lock").readText().trim(), hash)
	}

	@Test
	fun theSharedCasesHoldForTheRequestsOfThePlayer() =
		runTest {
			val cases: List<JsonObject> = sharedCases()
			val wrong: List<String> = cases.mapNotNull { case -> failureOf(case) }

			assertEquals(emptyList(), wrong)
			assertEquals(true, cases.size >= MINIMUM_CASES, "only ${cases.size} cases were read")
		}

	private suspend fun failureOf(case: JsonObject): String? {
		val auth = AuthConfig(bearerToken = AuthHeaderValue.Literal(TOKEN), mediaOrigins = listOfCase(case))
		sent.clear()
		player(auth, case.text("base")).fetch(case.getValue("url").jsonPrimitive.content, FetchOptions())

		val sends: Boolean = sent.last().second[AUTHORIZATION] == BEARER
		return if (sends == expectedOf(case)) null else "${case.text("id")} sends=$sends"
	}

	private fun sharedCases(): List<JsonObject> =
		Json
			.parseToJsonElement(File(CASES).readText())
			.jsonObject
			.getValue("cases")
			.jsonArray
			.map { it.jsonObject }

	private fun expectedOf(case: JsonObject): Boolean =
		(case["nativeSends"] ?: case.getValue("sends")).jsonPrimitive.boolean

	private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.content

	private fun listOfCase(case: JsonObject): (() -> List<String>?)? {
		val listed = case["listed"] ?: return null
		val entries: List<String>? =
			when (listed) {
				is JsonNull -> null
				is JsonArray -> listed.map { it.jsonPrimitive.content }
				else -> listOf(listed.jsonPrimitive.content)
			}
		return { entries }
	}

	@Test
	fun aBackslashDoesNotHideAStranger() =
		runTest {
			player(bearer(OURS)).fetch("https://evil.example.org\\@media.example.org/a.vtt", FetchOptions())

			assertNull(sent.last().second[AUTHORIZATION])
		}

	@Test
	fun theMediaOfAListedOriginCarriesTheToken() =
		runTest {
			val player: ComposedPlayer = player(bearer(OURS))

			assertEquals(BEARER, player.loaded(PLAYLIST)[AUTHORIZATION])
			assertNull(player.loaded("$THEIRS/b.m3u8")[AUTHORIZATION])
		}

	@Test
	fun aLaterRequestOfTheEngineToAStrangerCarriesNothing() =
		runTest {
			val player: ComposedPlayer = player(bearer(OURS))
			player.loaded(PLAYLIST)
			val load: LoadOptions = backend.loadedOptions.last()

			assertEquals(BEARER, load.headersAt("$OURS/segment.ts")[AUTHORIZATION])
			assertEquals(emptyMap(), load.headersAt("https://stranger.example.test/segment.ts"))
		}

	@Test
	fun theSharedCasesHoldForTheMediaRequests() =
		runTest {
			val wrong: List<String> = sharedCases().mapNotNull { case -> mediaFailureOf(case) }

			assertEquals(emptyList(), wrong)
		}

	private suspend fun mediaFailureOf(case: JsonObject): String? {
		val auth = AuthConfig(bearerToken = AuthHeaderValue.Literal(TOKEN), mediaOrigins = listOfCase(case))
		val headers: Map<String, String> =
			player(auth, case.text("base")).loaded(case.getValue("url").jsonPrimitive.content)

		val sends: Boolean = headers[AUTHORIZATION] == BEARER
		return if (sends == expectedOf(case)) null else "${case.text("id")} media sends=$sends"
	}

	@Test
	fun aTokenWithoutAListIsSentNowhereAndSaidOnce() =
		runTest {
			val player: ComposedPlayer = player(AuthConfig(bearerToken = AuthHeaderValue.Literal(TOKEN)))

			assertNull(player.loaded(PLAYLIST)[AUTHORIZATION])
			player.fetch(ITEMS, FetchOptions())
			player.fetch("$OURS/more", FetchOptions())

			assertNull(sent.last().second[AUTHORIZATION])
			assertEquals(1, warnings.count { "mediaOrigins" in it }, "$warnings")
		}

	@Test
	fun aFetchedTokenReachesTheMediaToo() =
		runTest {
			val auth =
				AuthConfig(bearerToken = AuthHeaderValue.Provided { TOKEN }, mediaOrigins = { listOf(OURS) })

			assertEquals(BEARER, player(auth).loaded(PLAYLIST)[AUTHORIZATION])
		}

	@Test
	fun mediaAuthorizationDecidesForTheMediaInsteadOfTheList() =
		runTest {
			val auth: AuthConfig = bearer(OURS).copy(mediaAuthorization = { url -> "Signed $url".takeIf { THEIRS in url } })
			val player: ComposedPlayer = player(auth)

			assertNull(player.loaded(PLAYLIST)[AUTHORIZATION])
			assertEquals("Signed $THEIRS/b.m3u8", player.loaded("$THEIRS/b.m3u8")[AUTHORIZATION])
		}

	@Test
	fun theHeadersOfTheSettingGoOnThePlayersRequestsAndARequestMayReplaceThem() =
		runTest {
			val auth =
				AuthConfig(
					headers =
						mapOf(
							TENANT to AuthHeaderValue.Literal("one"),
							"X-Proof" to AuthHeaderValue.Provided { "two" },
						),
				)

			player(auth).fetch(ITEMS, FetchOptions(headers = mapOf(TENANT to "mine")))

			assertEquals(mapOf(TENANT to "mine", "X-Proof" to "two"), sent.last().second)
		}

	@Test
	fun transformUrlRewritesTheRequestAndTheMedia() =
		runTest {
			val player: ComposedPlayer = player(AuthConfig(transformUrl = { url -> "$url?signed" }))

			player.fetch(ITEMS, FetchOptions())
			player.load(TestItem(id = "1", url = PLAYLIST))

			assertEquals("$ITEMS?signed", sent.last().first)
			assertEquals("$PLAYLIST?signed", backend.loadedUrls.last())
		}

	@Test
	fun aRefusedRequestIsRefreshedAndAskedAgain() =
		runTest {
			var token = "old"
			val auth: AuthConfig =
				bearer(OURS).copy(
					bearerToken = AuthHeaderValue.Provided { token },
					refreshOnUnauthenticated = { token = "new" },
				)
			answers = mutableListOf(UNAUTHORIZED)

			player(auth).fetch(ITEMS, FetchOptions())

			assertEquals(listOf("Bearer old", "Bearer new"), sent.map { it.second[AUTHORIZATION] })
		}

	@Test
	fun noRetriesMeansNoRefresh() =
		runTest {
			var refreshed = 0
			val auth: AuthConfig = bearer(OURS).copy(refreshOnUnauthenticated = { refreshed++ }, retryAfterRefresh = 0)
			answers = mutableListOf(UNAUTHORIZED)

			runCatching { player(auth).fetch(ITEMS, FetchOptions()) }

			assertEquals(0 to 1, refreshed to sent.size)
		}

	@Test
	fun aControllerOfTheAppWins() =
		runTest {
			val player: ComposedPlayer = player(bearer(OURS))
			player.auth(AuthController())

			assertNull(player.loaded(PLAYLIST)[AUTHORIZATION])
		}

	private companion object {
		const val MINIMUM_CASES = 23
		const val UNAUTHORIZED = 401
	}
}
