// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.ui.PlayerView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSurfaceView
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import androidx.compose.ui.test.v2.runComposeUiTest as runQueuedComposeUiTest

// Amlogic television boxes give a screen capture a gray stub for a SurfaceView; a texture is captured.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK_UNDER_TEST], shadows = [SurfaceViewWithSurface::class])
class PlayerSurfaceCapturableAndroidTest {
	private var capturable: Boolean by mutableStateOf(false)
	private var host: View? = null

	private fun ComposeUiTest.mount(surface: VideoSurface) {
		setContent { HostedSurface(surface) }
		waitForIdle()
	}

	@Composable
	private fun HostedSurface(surface: VideoSurface) {
		host = LocalView.current
		PlayerSurface(surface, Modifier, capturable = capturable)
	}

	private fun ComposeUiTest.switchTo(value: Boolean) {
		capturable = value
		waitForIdle()
	}

	private fun mountedViews(): List<PlayerView> = host?.let(::playerViewsIn).orEmpty()

	private fun pausedPlayer(): ExoPlayer =
		ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build().apply {
			setMediaItem(MediaItem.fromUri("https://media.example/film.mp4"), POSITION_MS)
		}

	@Test
	fun theDefaultDrawsOnASurfaceView() =
		runComposeUiTest {
			mount(VideoSurface(pausedPlayer()))

			assertIs<SurfaceView>(mountedViews().single().videoSurfaceView)
		}

	@Test
	fun aCapturableSurfaceDrawsOnATexture() =
		runComposeUiTest {
			capturable = true

			mount(VideoSurface(pausedPlayer()))

			assertIs<TextureView>(mountedViews().single().videoSurfaceView)
		}

	@Test
	fun aCapturableSurfaceShowsNoMedia3Controls() =
		runComposeUiTest {
			capturable = true

			mount(VideoSurface(pausedPlayer()))

			assertEquals(false, mountedViews().single().useController)
		}

	@Test
	fun turningCaptureOnWhilePlayingMovesTheSamePlayerToATexture() =
		runComposeUiTest {
			val player = pausedPlayer().apply { playWhenReady = true }
			mount(VideoSurface(player))

			switchTo(true)

			val view = mountedViews().single()
			assertIs<TextureView>(view.videoSurfaceView)
			assertSame(player, view.player)
			assertEquals(POSITION_MS to true, player.currentPosition to player.playWhenReady)
		}

	@Test
	fun turningCaptureOffReturnsToASurfaceView() =
		runComposeUiTest {
			val player = pausedPlayer()
			capturable = true
			mount(VideoSurface(player))

			switchTo(false)

			val view = mountedViews().single()
			assertIs<SurfaceView>(view.videoSurfaceView)
			assertSame(player, view.player)
			assertEquals(POSITION_MS to false, player.currentPosition to player.playWhenReady)
		}

	// lifetime/unmount
	@Test
	fun aViewClosedDuringLoadingStaysDetachedWhenTheEngineIsReady() =
		runQueuedComposeUiTest {
			val engine = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
			val surface = VideoSurface(engine)
			val visible = mutableStateOf(true)
			try {
				setContent { if (visible.value) HostedSurface(surface) }
				waitForIdle()
				val view = mountedViews().single()
				assertSame(engine, view.player)
				runOnIdle {
					engine.setMediaSource(SilenceMediaSource(5_000_000L))
					engine.prepare()
					assertEquals(Player.STATE_BUFFERING, engine.playbackState)
					visible.value = false
				}
				waitForIdle()
				assertNull(view.player)
				waitUntil(timeoutMillis = 5_000) { engine.playbackState == Player.STATE_READY }
				assertNull(view.player)
				assertEquals(emptyList(), mountedViews())
			} finally {
				engine.release()
			}
		}

	@Test
	fun aNewViewAsksForOneMoreDrawPass() {
		val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
		val view = RedrawCountingView(activity)
		activity.setContentView(view)
		shadowOf(Looper.getMainLooper()).idle()
		val before = view.redraws

		view.redrawOnceLaidOut()
		shadowOf(Looper.getMainLooper()).idle()

		assertEquals(before + 1, view.redraws)
	}

	// picture/one-control-bar
	@Test
	fun expandingThePictureAddsNoNativeTransportOverTheHostControls() =
		runComposeUiTest {
			val player = pausedPlayer()
			val surface = VideoSurface(player)
			var expanded by mutableStateOf(false)
			try {
				setContent {
					host = LocalView.current
					Box(if (expanded) Modifier.fillMaxSize() else Modifier.size(100.dp)) {
						PlayerSurface(surface, Modifier.fillMaxSize())
					}
				}
				val width = runOnIdle { mountedViews().single().width }
				runOnIdle { expanded = true }
				runOnIdle {
					val view = mountedViews().single()
					assertTrue(view.width > width)
					assertSame(player, view.player)
					assertFalse(view.useController)
					assertFalse(view.isControllerFullyVisible)
				}
			} finally {
				runOnIdle { player.release() }
			}
		}

	// lifetime/stale-view
	@Test
	fun detachingTheOldViewLateKeepsTheReplacementSurfaceActive() =
		runComposeUiTest {
			val player = pausedPlayer()
			val surface = VideoSurface(player)
			var old by mutableStateOf(true)
			var replacement by mutableStateOf(false)
			try {
				setContent {
					if (old) HostedSurface(surface)
					if (replacement) HostedSurface(surface)
				}
				val first = runOnIdle { mountedViews().single() }
				runOnIdle { replacement = true }
				val second = runOnIdle { mountedViews().single { it !== first } }
				runOnIdle { old = false }
				runOnIdle {
					assertNull(first.player)
					assertSame(second, mountedViews().single())
					assertSame(player, second.player)
					assertTrue(second.isShown)
					assertEquals(SURFACE_WIDTH, player.surfaceSize.width)
					assertEquals(SURFACE_HEIGHT, player.surfaceSize.height)
				}
			} finally {
				runOnIdle { player.release() }
			}
		}

	// lifetime/surface-swap
	@Test
	fun everyDrawDuringASwapShowsEachPlayerOnOnlyOneView() =
		runComposeUiTest {
			val first = pausedPlayer()
			val second = pausedPlayer()
			val left = VideoSurface(first)
			val right = VideoSurface(second)
			var swapped by mutableStateOf(false)
			val frames = DrawnPlayers(::mountedViews)
			try {
				setContent {
					Row {
						Box(Modifier.size(100.dp)) { HostedSurface(if (swapped) right else left) }
						Box(Modifier.size(100.dp)) { HostedSurface(if (swapped) left else right) }
					}
				}
				runOnIdle {
					assertEquals(listOf(first, second), mountedViews().map { it.player })
					checkNotNull(host).viewTreeObserver.addOnPreDrawListener(frames)
					swapped = true
				}
				runOnIdle {
					checkNotNull(host).viewTreeObserver.dispatchOnPreDraw()
					frames.assertSwapped(first, second)
				}
			} finally {
				runOnIdle {
					host?.viewTreeObserver?.removeOnPreDrawListener(frames)
					first.release()
					second.release()
				}
			}
		}
}

private fun playerViewsIn(view: View): List<PlayerView> =
	when (view) {
		is PlayerView -> listOf(view)
		is ViewGroup -> (0 until view.childCount).flatMap { playerViewsIn(view.getChildAt(it)) }
		else -> emptyList()
	}

private class DrawnPlayers(
	private val views: () -> List<PlayerView>,
) : ViewTreeObserver.OnPreDrawListener {
	private val frames = mutableListOf<List<Player?>>()

	override fun onPreDraw(): Boolean {
		frames.add(views().map { it.player })
		return true
	}

	fun assertSwapped(
		first: Player,
		second: Player,
	) {
		assertEquals(listOf(second, first), frames.last())
		frames.forEach { frame ->
			assertEquals(2, frame.size)
			assertEquals(setOf(first, second), frame.toSet())
		}
	}
}

private class RedrawCountingView(
	context: Context,
) : View(context) {
	var redraws: Int = 0

	override fun invalidate() {
		redraws += 1
		super.invalidate()
	}
}

// Robolectric's own holder has no Surface; a device's holder always has one.
@Implements(SurfaceView::class)
class SurfaceViewWithSurface : ShadowSurfaceView() {
	private val holderWithSurface: SurfaceHolder =
		object : FakeSurfaceHolder() {
			private val surface: Surface = Surface(SurfaceTexture(0))

			override fun getSurface(): Surface = surface

			override fun getSurfaceFrame(): Rect = Rect(0, 0, SURFACE_WIDTH, SURFACE_HEIGHT)
		}

	@Implementation
	override fun getHolder(): SurfaceHolder = holderWithSurface
}

private const val SDK_UNDER_TEST = 34
private const val SURFACE_WIDTH = 320
private const val SURFACE_HEIGHT = 180
private const val POSITION_MS = 90_000L
