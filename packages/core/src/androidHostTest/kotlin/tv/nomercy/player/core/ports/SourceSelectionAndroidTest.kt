// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.drm.DrmBindingResult
import tv.nomercy.player.core.drm.DrmConfig
import tv.nomercy.player.core.drm.DrmPlugin
import tv.nomercy.player.core.drm.DrmScheme
import tv.nomercy.player.core.drm.ExoPlayerDrmCapability
import tv.nomercy.player.core.drm.WidevineBinding
import tv.nomercy.player.core.events.LevelSwitchedPayload
import tv.nomercy.player.core.events.StreamLevelSwitchedPayload
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SourceSelectionAndroidTest {
	private fun picture(
		height: Int,
		bitrate: Int,
	): Format =
		Format
			.Builder()
			.setSampleMimeType(MimeTypes.VIDEO_H264)
			.setWidth(height * 16 / 9)
			.setHeight(height)
			.setPeakBitrate(bitrate)
			.build()

	// picture/playing-rung-announced
	@Test
	fun everyChangeOfPlayingQualityAnnouncesTheMenuIndexAndPictureLabelOnce() {
		val low = picture(360, 500_000)
		val high = picture(720, 2_500_000)
		val support = intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED)
		val tracks = Tracks(listOf(Tracks.Group(TrackGroup(low, high), true, support, booleanArrayOf(true, true))))
		val bus = StringEventBus()
		val playing = PlayingLevel(bus)
		val menu = mutableListOf<Any?>()
		val log = mutableListOf<Any?>()
		bus.on(CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED) { menu += it }
		bus.on(CanonicalBackendEvent.LEVEL_SWITCHED) { log += it }

		for (format in listOf(low, high, high, low)) playing.inputFormat(tracks, format)

		assertEquals(listOf<Any?>(LevelSwitchedPayload(0.0), LevelSwitchedPayload(1.0), LevelSwitchedPayload(0.0)), menu)
		val small = StreamLevelSwitchedPayload(0.0, "360p")
		assertEquals(listOf<Any?>(small, StreamLevelSwitchedPayload(1.0, "720p"), small), log)
	}

	// system-setup/drm-keys-bound
	@Test
	fun aWidevineChallengePostsToTheBoundLicenseServerAndReturnsItsBytes() =
		runTest {
			val endpoint = "https://example.com/license"
			val config = DrmConfig(DrmScheme.WIDEVINE, licenseUrl = endpoint)
			val challenge = byteArrayOf(1, 2, 3)
			val license = byteArrayOf(4, 5, 6)
			val requests = mutableListOf<Pair<String, FetchOptions>>()
			val player =
				ComposedPlayer(
					backend = FakeMediaBackend(),
					scope = backgroundScope,
					fetcher = { url, options ->
						requests += url to options
						FetchResponse(status = 200, bytes = license)
					},
				)
			player.setup()
			val plugin = DrmPlugin(config, ExoPlayerDrmCapability())
			player.addPlugin(plugin)

			assertEquals(DrmBindingResult.Ready, WidevineBinding().prepare(config))
			assertContentEquals(license, plugin.fetchLicense(challenge))
			val (url, options) = requests.single()
			assertEquals(endpoint, url)
			assertEquals("POST", options.method)
			assertContentEquals(challenge, options.bodyBytes)
		}
}
