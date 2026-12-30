// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.plugin.BrowseNode
import tv.nomercy.player.core.plugin.EmptyBrowseTree
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class RestMediaControllerAndroidTest {
	private val application = RuntimeEnvironment.getApplication()
	private val main = shadowOf(Looper.getMainLooper())
	private val backend = FakeMediaBackend().apply { durationValue = 120.0 }
	private val song = TestItem("first", "https://example.com/first.mp3", "First")
	private val next = TestItem("second", "https://example.com/second.mp3", "Second")
	private val last = TestItem("third", "https://example.com/third.mp3", "Third")

	private fun withBrowser(
		notification: Boolean = false,
		check: (MediaBrowser) -> Unit,
	) {
		val session = SharedLibrarySession.obtain(application, Dispatchers.Main.immediate)
		val hints = Bundle()
		if (notification) hints.putBoolean(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG, true)
		val pending = MediaBrowser.Builder(application, session.token).setConnectionHints(hints).buildAsync()
		try {
			main.idle()
			val browser = pending.get(5, TimeUnit.SECONDS)
			if (notification) checkNotNull(session.mediaNotificationControllerInfo)
			check(browser)
		} finally {
			MediaBrowser.releaseFuture(pending)
			main.idle()
			SharedLibrarySession.releaseIfIdle()
		}
	}

	// system-media/long-catalog
	@Test
	fun everySongInALongLibraryResponseReachesTheCarInOrder() {
		val songs = List(4096) { index -> BrowseNode("song-$index", "Song $index", playable = true) }
		val previous = PlatformEnvironment.browseTree
		val library =
			object : EmptyBrowseTree() {
				override suspend fun children(parentId: String): List<BrowseNode> = songs
			}
		PlatformEnvironment.installBrowseTree(library)
		try {
			withBrowser { browser ->
				val pending = browser.getChildren(EmptyBrowseTree.ROOT_ID, 0, songs.size, null)
				main.idle()
				val rows = checkNotNull(pending.get(5, TimeUnit.SECONDS).value)
				assertEquals(songs.map { it.id }, rows.map { it.mediaId })
				assertEquals(songs.map { it.title }, rows.map { it.mediaMetadata.title.toString() })
			}
		} finally {
			PlatformEnvironment.installBrowseTree(previous)
		}
	}

	private suspend fun TestScope.withMusic(check: suspend (ComposedPlayer, MediaSessionPlugin) -> Unit) {
		val player = ComposedPlayer(backend, scope = backgroundScope)
		val commands = PlayerTransportCommands(player, backgroundScope)
		val plugin = MediaSessionPlugin(commands) { Media3SystemTransport(application) }
		try {
			player.setup()
			player.addPlugin(plugin)
			player.queue(listOf(song, next, last))
			player.play()
			testScheduler.runCurrent()
			main.idleFor(Duration.ofSeconds(1))
			assertTrue(checkNotNull(PlaybackForegroundSession.session.value).player.isPlaying)
			check(player, plugin)
		} finally {
			player.dispose()
			SharedLibrarySession.releaseIfIdle()
			PlaybackForegroundSession.startRequested.set(false)
		}
	}

	private fun pressHeadsetKey(
		service: NoMercyPlaybackService,
		press: Int,
	) {
		listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
			val intent = Intent(Intent.ACTION_MEDIA_BUTTON)
			intent.putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, KeyEvent.KEYCODE_HEADSETHOOK))
			service.onStartCommand(intent, 0, press * 2 + action)
			main.idle()
		}
	}

	private fun TestScope.doublePress() {
		val service = Robolectric.buildService(NoMercyPlaybackService::class.java).create()
		try {
			service.startCommand(0, 1)
			main.idleFor(Duration.ofSeconds(3))
			pressHeadsetKey(service.get(), 1)
			testScheduler.runCurrent()
			main.idleFor(Duration.ofMillis(100))
			pressHeadsetKey(service.get(), 2)
			main.idleFor(Duration.ofSeconds(1))
			testScheduler.runCurrent()
		} finally {
			service.destroy()
		}
	}

	// system-media/double-press
	@Test
	fun twoQuickHeadsetPressesSkipExactlyOneSong() =
		runTest {
			withMusic { player, _ ->
				withBrowser(notification = true) { browser ->
					assertTrue(browser.hasNextMediaItem())
					assertEquals(song.id, player.item()?.id)

					doublePress()

					assertEquals(next.id, player.item()?.id)
					assertEquals(listOf(song.url, next.url), backend.loadedUrls)
				}
			}
		}

	// system-media/notification-resume
	@Test
	fun aControllerCanResumeMusicAfterTheSessionGoesIdle() =
		runTest {
			withMusic { player, plugin ->
				player.pause()
				plugin.clearMetadata()
				testScheduler.runCurrent()
				main.idleFor(Duration.ofSeconds(4))
				assertEquals(song.id, player.item()?.id)
				withBrowser(notification = true) { browser ->
					assertEquals(Player.STATE_IDLE, browser.playbackState)
					assertTrue(browser.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
					browser.play()
					main.idle()
					testScheduler.runCurrent()
					main.idleFor(Duration.ofSeconds(1))
					testScheduler.runCurrent()
					main.idle()

					assertEquals(PlayState.PLAYING, player.playState())
					val reported = browser.playbackState
					assertTrue(browser.isPlaying, "The player resumed but the controller still reports state $reported")
					assertEquals(song.title, browser.mediaMetadata.title.toString())
				}
			}
		}

	// system-media/foreground
	@Test
	fun musicKeepsPlayingWhenTheLastActivityStops() =
		runTest {
			// Robolectric replaces the application between tests but keeps the process-wide player context.
			PlatformEnvironment.reset()
			captureApplicationContext(application)
			assertSame(application, PlatformEnvironment.requireContext().androidContext)
			val activity = Robolectric.buildActivity(Activity::class.java).setup()
			try {
				withMusic { player, _ ->
					assertTrue(ApplicationVisibility.isVisible())
					val session = checkNotNull(PlaybackForegroundSession.session.value)
					val before = session.player.currentPosition
					activity.pause().stop()
					testScheduler.runCurrent()
					main.idleFor(Duration.ofSeconds(3))

					assertFalse(ApplicationVisibility.isVisible())
					assertEquals(PlayState.PLAYING, player.playState())
					assertTrue(session.player.isPlaying)
					assertTrue(session.player.currentPosition > before)
				}
			} finally {
				activity.destroy()
				application.unregisterActivityLifecycleCallbacks(ApplicationVisibility)
				PlatformEnvironment.reset()
			}
		}
}
