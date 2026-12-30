// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.graphics.Bitmap
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val COVER_PATH = "/album.png"
private const val SONG_TITLE = "First"

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RestSessionArtworkAndroidTest {
	private val application = RuntimeEnvironment.getApplication()
	private val main = shadowOf(Looper.getMainLooper())

	private fun cover(width: Int): MockResponse {
		val bitmap = BufferedImage(width, width / 2, BufferedImage.TYPE_INT_RGB)
		val bytes = ByteArrayOutputStream()
		check(ImageIO.write(bitmap, "png", bytes))
		bitmap.flush()
		return MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(bytes.toByteArray()))
	}

	private fun MockWebServer.serveCover(width: Int): String {
		val image = cover(width)
		dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse =
					if (request.path == COVER_PATH) image.clone() else MockResponse().setResponseCode(404)
			}
		return url(COVER_PATH).toString()
	}

	private fun withCover(
		width: Int,
		check: (MediaSession, MockWebServer) -> Unit,
	) {
		val provider = Robolectric.buildContentProvider(NoMercyArtworkProvider::class.java)
		PlatformEnvironment.install(PlatformContext(application))
		provider.create(application.packageName + ".nomercy-artwork")
		val transport = Media3SystemTransport(application)
		try {
			MockWebServer().use { images ->
				transport.setNowPlaying(NowPlaying(SONG_TITLE, artworkUrl = images.serveCover(width)))
				main.idleFor(Duration.ofSeconds(1))
				check(checkNotNull(PlaybackForegroundSession.session.value), images)
			}
		} finally {
			transport.release()
			SharedLibrarySession.releaseIfIdle()
			provider.shutdown()
			PlatformEnvironment.reset()
			clearArtworkHeaderProviders()
		}
	}

	private fun loadCover(session: MediaSession): Bitmap {
		val metadata = session.player.mediaMetadata
		assertEquals(SONG_TITLE, metadata.title.toString())
		val pending = checkNotNull(session.bitmapLoader.loadBitmapFromMetadata(metadata))
		return pending.get(10, TimeUnit.SECONDS)
	}

	// system-media/artwork
	@Test
	fun theLockScreenLoadsAnotherHostsCoverWithoutSendingTheMediaLogin() {
		PlatformEnvironment.installArtworkRequestHeaders { url ->
			if (url.startsWith("https://media.example.com/")) mapOf("Authorization" to "Bearer example") else emptyMap()
		}
		withCover(320) { session, images ->
			val bitmap = loadCover(session)
			val request = checkNotNull(images.takeRequest(5, TimeUnit.SECONDS))
			assertEquals(COVER_PATH, request.path)
			assertNull(request.getHeader("Authorization"))
			assertEquals(320, bitmap.width)
			assertEquals(160, bitmap.height)
		}
	}

	// The host has no System UI. Post the session's decoded picture through Android's notification API.
	private fun postCard(
		session: MediaSession,
		bitmap: Bitmap,
	): Notification {
		val manager = application.getSystemService(NotificationManager::class.java)
		val channel = NotificationChannel("music", "Music", NotificationManager.IMPORTANCE_LOW)
		manager.createNotificationChannel(channel)
		val card =
			Notification
				.Builder(application, channel.id)
				.setStyle(Notification.MediaStyle().setMediaSession(session.platformToken))
				.setSmallIcon(android.R.drawable.ic_media_play)
				.setContentTitle(session.player.mediaMetadata.title)
				.setLargeIcon(bitmap)
				.build()
		return try {
			manager.notify(1, card)
			manager.activeNotifications.single().notification
		} finally {
			manager.cancel(1)
			manager.deleteNotificationChannel(channel.id)
		}
	}

	// system-media/large-artwork
	@Test
	fun theNotificationCanReadALargeCoverAtABoundedSize() =
		withCover(4096) { session, _ ->
			val bitmap = loadCover(session)
			assertTrue(bitmap.width in 1..720)
			assertEquals(bitmap.width, bitmap.height * 2)
			val card = postCard(session, bitmap)
			assertNotNull(card.getLargeIcon())
			assertEquals(SONG_TITLE, card.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
		}
}
