// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.nomercy.player.core.ports.ExoPlayerVideoBackend
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class AssPausedRepaintDeviceTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val errors = CopyOnWriteArrayList<PlaybackException>()
	private val releases = CopyOnWriteArrayList<Long>()

	@Test
	fun replacingSubtitlesOnAPausedVideoRepaintsTheSamePicture() {
		val context = instrumentation.targetContext
		val clip = File.createTempFile("paused-", ".mp4", context.cacheDir)
		val native = nativeRenderer()
		val frames = AssVideoEffect(Long.MAX_VALUE).also { it.renderer = native }
		var screen: Screen? = null
		val scenario = ActivityScenario.launch(ComponentActivity::class.java)
		try {
			copyTone(clip)
			val script =
				AssDeviceScripts.BOUNDARIES
					.substringBefore("Dialogue: 0,0:00:08.08")
					.replace("0:00:08.03", "0:00:00.00")
			native.loadTrack(script)
			val shown = showPaused(scenario, frames, clip).also { screen = it }
			awaitColor(shown.view, red = true)
			val paused = pausedPicture(shown.backend)
			native.loadTrack(script.replace("H0000FF", "HFF0000"))
			frames.invalidate()
			onMain { shown.backend.redrawVideoEffect() }
			awaitColor(shown.view, red = false)
			assertSamePicture(shown.backend, paused)
		} finally {
			onMain { screen?.backend?.release() }
			scenario.close()
			frames.detach()
			native.release()
			clip.delete()
		}
	}

	private class Screen(
		val view: SurfaceView,
		val backend: ExoPlayerVideoBackend,
	)

	private data class PausedPicture(
		val position: Long,
		val presented: Double,
		val releases: List<Long>,
	)

	private fun copyTone(clip: File) {
		checkNotNull(javaClass.getResourceAsStream("/tone10s.mp4")).use { input ->
			clip.outputStream().use { input.copyTo(it) }
		}
	}

	private fun showPaused(
		scenario: ActivityScenario<ComponentActivity>,
		frames: AssVideoEffect,
		clip: File,
	): Screen {
		var screen: Screen? = null
		scenario.onActivity { activity ->
			val view = SurfaceView(activity)
			activity.setContentView(view)
			// The clip has no playlist item to enable the effect, so the factory is always on.
			val always = { frames() }
			screen = Screen(view, playPaused(ExoPlayerVideoBackend(activity, videoEffect = always), view, clip))
		}
		return checkNotNull(screen)
	}

	private fun pausedPicture(player: ExoPlayerVideoBackend): PausedPicture {
		waitUntil { onMain { player.exoPlayer.playbackState == Player.STATE_READY } }
		val position = onMain { player.exoPlayer.currentPosition }
		val paused = PausedPicture(position, checkNotNull(player.presentedTime()), releases.toList())
		assertTrue(paused.releases.isNotEmpty())
		return paused
	}

	private fun assertSamePicture(
		player: ExoPlayerVideoBackend,
		paused: PausedPicture,
	) {
		onMain {
			assertEquals(paused.position, player.exoPlayer.currentPosition)
			assertEquals(paused.presented, player.presentedTime())
			assertEquals(paused.releases, releases.toList())
			assertTrue(!player.exoPlayer.playWhenReady && errors.isEmpty())
		}
	}

	private fun playPaused(
		backend: ExoPlayerVideoBackend,
		view: SurfaceView,
		clip: File,
	): ExoPlayerVideoBackend {
		backend.onFrameAnnounced { _, releaseNs -> releases.add(releaseNs) }
		backend.exoPlayer.apply {
			addListener(
				object : Player.Listener {
					override fun onPlayerError(error: PlaybackException) {
						errors.add(error)
					}
				},
			)
			setVideoSurfaceView(view)
			setMediaItem(MediaItem.fromUri(Uri.fromFile(clip)))
			prepare()
		}
		return backend
	}

	private fun awaitColor(
		view: SurfaceView,
		red: Boolean,
	) {
		val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
		val handler = Handler(Looper.getMainLooper())
		try {
			waitUntil {
				if (errors.isNotEmpty()) throw AssertionError("Paused video failed", errors.first())
				view.holder.surface.isValid && showsColor(view, pixel, handler, red)
			}
		} finally {
			pixel.recycle()
		}
	}

	private fun showsColor(
		view: SurfaceView,
		pixel: Bitmap,
		handler: Handler,
		red: Boolean,
	): Boolean {
		val copied = CountDownLatch(1)
		var status = PixelCopy.ERROR_UNKNOWN
		PixelCopy.request(view, pixel, {
			status = it
			copied.countDown()
		}, handler)
		check(copied.await(2, TimeUnit.SECONDS))
		val color = pixel.getPixel(0, 0)
		val difference = Color.red(color) - Color.blue(color)
		return status == PixelCopy.SUCCESS && (if (red) difference > 190 else difference < -190)
	}

	private fun waitUntil(condition: () -> Boolean) {
		runBlocking { withTimeout(15_000) { while (!condition()) delay(16) } }
	}

	private fun <T> onMain(block: () -> T): T {
		var result: Result<T>? = null
		instrumentation.runOnMainSync { result = runCatching(block) }
		return checkNotNull(result).getOrThrow()
	}
}
