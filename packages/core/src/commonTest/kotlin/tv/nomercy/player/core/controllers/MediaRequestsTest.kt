// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugins.cast.CastMediaInfo
import tv.nomercy.player.core.plugins.cast.CastMediaMetadata
import tv.nomercy.player.core.plugins.cast.CastSenderOptions
import tv.nomercy.player.core.plugins.cast.CastSenderPlugin
import tv.nomercy.player.core.plugins.cast.FakeSession
import tv.nomercy.player.core.plugins.cast.RecordingTransport
import tv.nomercy.player.core.plugins.cast.RecordingVolume
import tv.nomercy.player.core.ports.AuthConfig
import tv.nomercy.player.core.ports.AuthHeaderValue
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.FetchOptions
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.Fetcher
import tv.nomercy.player.core.ports.Logger
import tv.nomercy.player.core.ports.NoSystemTransport
import tv.nomercy.player.core.ports.NowPlaying
import tv.nomercy.player.core.ports.Platform
import tv.nomercy.player.core.ports.PreloadAsset
import tv.nomercy.player.core.ports.PreloadStrategy
import tv.nomercy.player.core.ports.UnconfiguredPlatform
import tv.nomercy.player.core.ports.UrlCategory
import tv.nomercy.player.core.ports.UrlResolution
import tv.nomercy.player.core.ports.WakeLock
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

private const val SERVER = "https://example.com"
private const val IMAGES = "$SERVER/images"
private const val COVER = "/music/cover.jpg"
private const val NEXT_PATH = "/next.mp3"
private const val AUTHORIZATION = "Authorization"
private const val BEARER = "Bearer placeholder"
private const val LEAD = 3.0
private val nextSong = TestItem("next", url = NEXT_PATH)
private val access = AuthConfig(bearerToken = AuthHeaderValue.Literal("placeholder"), mediaOrigins = { listOf(SERVER) })

private class RequestRig(
	scope: TestScope,
	fetcher: Fetcher,
) {
	val backend = FakeMediaBackend()
	var acquisitions = 0
		private set

	private val platform =
		object : Platform by UnconfiguredPlatform {
			override val wakeLock =
				object : WakeLock {
					private var held = false

					override suspend fun acquire() {
						acquisitions++
						held = true
					}

					override suspend fun release() {
						held = false
					}

					override fun isHeld(): Boolean = held

					override fun isSupported(): Boolean = true
				}
		}

	val player = ComposedPlayer(backend = backend, platform = platform, scope = scope.backgroundScope, fetcher = fetcher)

	suspend fun prepare(lead: Double = LEAD) {
		player.queue(listOf(TestItem("first", url = "/first.mp3"), nextSong))
		player.setup(PlayerConfig(baseUrl = SERVER, auth = access, preloadLeadSeconds = lead))
		player.setPreloadStrategy(
			object : PreloadStrategy by player.preloadStrategy() {
				override fun assetsToPreload(item: PlaylistItem): List<PreloadAsset> =
					listOf(PreloadAsset(url = item.url, category = "media"))
			},
		)
	}

	fun tick(position: Double) {
		backend.durationValue = 100.0
		backend.currentTimeValue = position
		backend.fire(CanonicalBackendEvent.TIME_UPDATE)
	}
}

private suspend fun TestScope.preloading(fetcher: Fetcher): RequestRig = RequestRig(this, fetcher).also { it.prepare() }

@OptIn(ExperimentalCoroutinesApi::class)
class MediaRequestsTest {
	// start/preload-option
	@Test
	fun theAppCanFetchOnlyMetadataForTheFirstSongUntilPlay() =
		runTest {
			val requests = mutableListOf<String>()
			val rig =
				preloading { url, options ->
					requests += "${options.method} $url"
					FetchResponse(status = 200)
				}
			val first = rig.player.queue().first()
			rig.player.preloadNow(first)
			runCurrent()
			assertEquals(listOf("HEAD $SERVER${first.url}"), requests)
			assertEquals(emptyList(), rig.backend.loadedUrls)
			rig.player.play()
			assertEquals(listOf("$SERVER${first.url}"), rig.backend.loadedUrls)
		}

	// start/no-preload
	@Test
	fun disablingPreloadKeepsTheNextSongOffTheNetworkUntilSelected() =
		runTest {
			val requests = mutableListOf<String>()
			val rig =
				RequestRig(this) { url, _ ->
					requests += url
					FetchResponse(status = 200)
				}
			rig.prepare(lead = 0.0)
			rig.player.play()
			rig.tick(99.9)
			runCurrent()
			assertEquals(emptyList(), requests)
			assertEquals(listOf("$SERVER/first.mp3"), rig.backend.loadedUrls)
			rig.player.next()
			assertEquals("$SERVER$NEXT_PATH", rig.backend.loadedUrls.last())
		}

	// queue/preload-events
	@Test
	fun theAppGetsCompletionOnlyAfterTheNextSongsMetadataArrives() =
		runTest {
			val response = CompletableDeferred<FetchResponse>()
			val events = mutableListOf<String>()
			val rig =
				preloading { url, options ->
					events += "${options.method} $url"
					response.await()
				}
			rig.player.on(CoreEvents.PreloadComplete) { events += it.item.id }
			rig.player.play()
			rig.tick(98.0)
			runCurrent()
			val request = "HEAD $SERVER$NEXT_PATH"
			assertEquals(listOf(request), events)
			response.complete(FetchResponse(status = 200))
			runCurrent()
			assertEquals(listOf(request, nextSong.id), events)
		}

	// system-setup/url-warning-reaches-logger
	@Test
	fun aRelativePosterWarningReachesThePlayerLoggerWithoutSetupLogging() =
		runTest {
			val warnings = mutableListOf<String>()
			val logger =
				object : Logger by SilentLogger {
					override fun warn(
						message: String,
						vararg args: Any?,
					) {
						warnings += message
					}
				}
			val player = ComposedPlayer(backend = FakeMediaBackend(), logger = logger, scope = backgroundScope)
			player.setup()
			player.resolveUrl(COVER, UrlCategory.POSTER)
			player.resolveUrl("$IMAGES$COVER", UrlCategory.POSTER)
			assertEquals(1, warnings.count { COVER in it })
		}

	private suspend fun ComposedPlayer.publishCoverToSystem(url: String): String? {
		var shown: String? = null
		val transport =
			object : NoSystemTransport() {
				override fun setNowPlaying(nowPlaying: NowPlaying) {
					shown = nowPlaying.artworkUrl
				}
			}
		val session =
			object : MediaSessionPlugin(RecordingTransport(), openTransport = { transport }) {
				override fun nowPlayingFor(item: PlaylistItem): NowPlaying = super.nowPlayingFor(item).copy(artworkUrl = url)
			}
		queue(listOf(nextSong))
		addPlugin(session)
		return shown
	}

	// picture/artwork-base
	@Test
	fun thePlayerSystemAndReceiverGetTheCoverFromTheImageBase() =
		runTest {
			val requests = mutableListOf<Pair<String, String?>>()
			val player =
				ComposedPlayer(
					backend = FakeMediaBackend(),
					scope = backgroundScope,
					fetcher = { url, options ->
						requests += url to options.headers[AUTHORIZATION]
						FetchResponse(status = 200)
					},
				)
			player.setup(PlayerConfig(baseUrl = "$SERVER/media", baseImageUrl = IMAGES, auth = access))
			val cover = player.resolveUrl(COVER, UrlCategory.POSTER).href
			player.fetch(cover, FetchOptions())
			assertEquals(listOf<Pair<String, String?>>("$IMAGES$COVER" to BEARER), requests)
			assertEquals("$IMAGES$COVER", player.publishCoverToSystem(cover))

			val receiver = FakeSession()
			val options = CastSenderOptions()
			val sender = CastSenderPlugin(RecordingTransport(), RecordingVolume(), receiver, options)
			player.addPlugin(sender, options)
			val metadata = CastMediaMetadata(extras = mapOf("images" to listOf(mapOf("url" to COVER))))
			sender.cast(CastMediaInfo(NEXT_PATH, "audio/mpeg", metadata), 0.0)
			assertEquals(
				listOf(mapOf("url" to "$IMAGES$COVER")),
				receiver.loaded
					?.metadata
					?.extras
					?.get("images"),
			)
		}

	// picture/preload-failure-not-done
	@Test
	fun aMissingNextSongReportsFailureWithoutAnnouncingCompletion() =
		runTest {
			val rig = preloading { _, _ -> FetchResponse(status = 404) }
			val outcomes = mutableListOf<String>()
			rig.player.on(CoreEvents.PreloadError) { outcomes += "error:${it.item.id}" }
			rig.player.on(CoreEvents.PreloadComplete) { outcomes += "complete:${it.item.id}" }
			rig.player.preloadNow(nextSong)
			assertEquals(listOf("error:next"), outcomes)
		}

	// picture/preload-uses-auth
	@Test
	fun aSkipCancelsTheAuthorizedRequestForTheNextSong() =
		runTest {
			val requests = mutableListOf<Pair<String, String?>>()
			var canceled = false
			val rig =
				preloading { url, options ->
					requests += url to options.headers[AUTHORIZATION]
					try {
						awaitCancellation()
					} finally {
						canceled = true
					}
				}
			rig.tick(98.0)
			runCurrent()
			assertEquals(listOf<Pair<String, String?>>("$SERVER$NEXT_PATH" to BEARER), requests)
			assertTrue(!canceled)
			rig.player.next()
			runCurrent()
			assertTrue(canceled)
		}

	// picture/url-fragment
	@Test
	fun aTimeFragmentLeavesTheManifestTypeAndTokenQueryIntact() {
		val source = UrlResolution.resolve("/film.m3u8?token=placeholder#t=45", SERVER)
		assertEquals("m3u8", source.extension)
		assertEquals(listOf("token" to "placeholder"), source.queryParameters())
		assertEquals("#t=45", source.fragment)
		assertEquals("$SERVER/film.m3u8?token=placeholder#t=45", source.href)
	}

	// picture/url-join-linear
	@Test
	fun aLongRunOfSlashesDoesNotDelayTheNextTrack() {
		val base = SERVER + "/".repeat(60_000 - SERVER.length - 1) + "a"
		val elapsed =
			measureTime {
				assertEquals("$base$NEXT_PATH", UrlResolution.resolve(NEXT_PATH, base).href)
			}
		assertTrue(elapsed < 100.milliseconds, "Joining the track took $elapsed")
	}

	// system-setup/artwork-url-once
	@Test
	fun aCoverAlreadyInTheMusicFolderKeepsJustOneMusicFolder() =
		runTest {
			val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)
			player.setup(PlayerConfig(baseImageUrl = "$IMAGES/music/"))
			assertEquals("$IMAGES$COVER", player.resolveUrl(COVER, UrlCategory.POSTER).href)
		}

	// protection/fallback-origin
	@Test
	fun aRetryOnAnotherOriginLeavesAuthorizationBehind() =
		runTest {
			val backup = "https://backup.example.com"
			val requests = mutableListOf<Pair<String, String?>>()
			val player =
				ComposedPlayer(
					backend = FakeMediaBackend(),
					scope = backgroundScope,
					fetcher = { url, options ->
						requests += url to options.headers[AUTHORIZATION]
						FetchResponse(status = if (requests.size == 1) 503 else 200)
					},
				)
			val auth = access.copy(transformUrl = { url -> if (requests.isEmpty()) url else url.replace(SERVER, backup) })
			player.setup(PlayerConfig(baseUrl = SERVER, auth = auth))

			player.fetch("$SERVER$NEXT_PATH", FetchOptions())

			assertEquals(listOf("$SERVER$NEXT_PATH" to BEARER, "$backup$NEXT_PATH" to null), requests)
		}

	// system-setup/authless-plugin-fetch
	@Test
	fun disablingAuthenticationLeavesBothAttemptsWithoutCredentials() =
		runTest {
			val headers = mutableListOf<Map<String, String>>()
			val player =
				ComposedPlayer(
					backend = FakeMediaBackend(),
					scope = backgroundScope,
					fetcher = { _, options ->
						headers += options.headers
						FetchResponse(status = if (headers.size == 2) 503 else 200)
					},
				)
			player.setup(PlayerConfig(baseUrl = SERVER, auth = access))
			player.fetch(SERVER, FetchOptions())
			player.auth(null)
			player.fetch(SERVER, FetchOptions())
			assertEquals(listOf(mapOf(AUTHORIZATION to BEARER), emptyMap(), emptyMap()), headers)
		}

	// system-setup/plugin-stream-url-as-given
	@Test
	fun anAbsolutePluginStreamReachesTheEngineUnchanged() =
		runTest {
			val backend = FakeMediaBackend()
			val player = ComposedPlayer(backend = backend, scope = backgroundScope)
			player.setup(PlayerConfig(baseUrl = "$SERVER/media"))
			val stream = "https://stream.example.com/live.m3u8?part=1%2F2"
			player.load(TestItem("live", url = stream))
			assertEquals(listOf(stream), backend.loadedUrls)
		}

	// system-setup/preload-resolved-url
	@Test
	fun theLeadWindowWarmsTheResolvedTrackWithOneWakeLock() =
		runTest {
			val requests = mutableListOf<String>()
			val rig =
				preloading { url, _ ->
					requests += url
					FetchResponse(status = 200)
				}
			rig.player.play()
			rig.tick(96.0)
			runCurrent()
			assertTrue(requests.isEmpty())
			rig.tick(97.0)
			runCurrent()
			rig.tick(98.0)
			runCurrent()
			assertEquals(listOf("$SERVER$NEXT_PATH"), requests)
			assertEquals(1, rig.acquisitions)
		}
}
