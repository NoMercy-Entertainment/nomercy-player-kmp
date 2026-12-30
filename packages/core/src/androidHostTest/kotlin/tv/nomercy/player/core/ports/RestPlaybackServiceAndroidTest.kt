// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.app.NotificationManager
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RestPlaybackServiceAndroidTest {
	private val application = RuntimeEnvironment.getApplication()
	private val main = shadowOf(Looper.getMainLooper())
	private val track = NowPlaying("First")

	private fun withTransport(check: (Media3SystemTransport) -> Unit) {
		val transport = Media3SystemTransport(application)
		try {
			check(transport)
		} finally {
			transport.release()
			SharedLibrarySession.releaseIfIdle()
			PlaybackForegroundSession.startRequested.set(false)
		}
	}

	// system-media/idle-service
	@Test
	fun selectingMusicWaitsForPlaybackBeforeStartingTheService() =
		withTransport { transport ->
			transport.setNowPlaying(track)
			transport.setPlaybackState(TransportPlaybackState.PAUSED, 0, 1.0)
			main.idleFor(Duration.ofSeconds(12))
			assertNull(shadowOf(application).nextStartedService)

			transport.setPlaybackState(TransportPlaybackState.PLAYING, 0, 1.0)
			assertEquals(NoMercyPlaybackService::class.java.name, shadowOf(application).nextStartedService.component?.className)
		}

	// system-media/idle-card
	@Test
	fun anEmptySessionLeavesTheNotificationShadeClear() =
		withTransport { transport ->
			val controller = Robolectric.buildService(NoMercyPlaybackService::class.java).create()
			try {
				val session = controller.get().sessions.single()
				transport.setNowPlaying(track)
				transport.setPlaybackState(TransportPlaybackState.PAUSED, 0, 1.0)
				main.idleFor(Duration.ofSeconds(1))
				assertEquals(1, session.player.mediaItemCount)

				transport.clearNowPlaying()
				main.idleFor(Duration.ofSeconds(4))
				val manager = application.getSystemService(NotificationManager::class.java)
				assertEquals(0, session.player.mediaItemCount)
				assertTrue(manager.activeNotifications.isEmpty())
			} finally {
				controller.destroy()
			}
		}

	private fun duringPlayback(check: (Media3SystemTransport, NoMercyPlaybackService) -> Unit) =
		withTransport { transport ->
			transport.setNowPlaying(track)
			transport.setPlaybackState(TransportPlaybackState.PLAYING, 0, 1.0)
			val intent = checkNotNull(shadowOf(application).nextStartedService)
			val controller = Robolectric.buildService(NoMercyPlaybackService::class.java, intent).create()
			try {
				controller.startCommand(0, 1)
				main.idleFor(Duration.ofSeconds(5))
				assertTrue(shadowOf(controller.get()).lastForegroundNotificationId > 0)
				check(transport, controller.get())
			} finally {
				controller.destroy()
			}
		}

	// system-media/pause-grace
	@Test
	fun aBriefPauseKeepsTheServiceAliveForResume() =
		duringPlayback { transport, service ->
			transport.setPlaybackState(TransportPlaybackState.PAUSED, 1000, 1.0)
			main.idleFor(Duration.ofSeconds(2))
			assertFalse(shadowOf(service).isStoppedBySelf)
			transport.setPlaybackState(TransportPlaybackState.PLAYING, 1000, 1.0)
			main.idleFor(Duration.ofSeconds(1))
			assertNull(shadowOf(application).nextStartedService)
			assertTrue(checkNotNull(PlaybackForegroundSession.session.value).player.isPlaying)
		}

	// system-media/stop-service
	@Test
	fun stoppingTheLastSessionStopsTheService() =
		duringPlayback { transport, service ->
			transport.clear()
			main.idleFor(Duration.ofSeconds(2))
			assertNull(PlaybackForegroundSession.session.value)
			assertTrue(shadowOf(service).isStoppedBySelf)
		}
}
