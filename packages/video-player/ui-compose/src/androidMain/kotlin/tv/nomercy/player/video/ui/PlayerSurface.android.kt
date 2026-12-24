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
import android.content.ContextWrapper
import android.view.LayoutInflater
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import tv.nomercy.player.core.ports.AndroidScreenWakeLock
import tv.nomercy.player.core.ports.ExoPlayerVideoBackend
import tv.nomercy.player.core.ports.VideoBackend
import tv.nomercy.player.video.Stretching

/**
 * Draws whichever engine the device got.
 *
 * Media3 renders itself and is mounted as a view; libmpv decodes into a buffer
 * and its frames are drawn by the same canvas the desktop uses. The branch is
 * on what the surface HOLDS rather than on a flag, so an engine that produces
 * frames cannot be mounted into a view that expects a player.
 */
@Composable
public actual fun PlayerSurface(
	surface: VideoSurface,
	modifier: Modifier,
	stretching: Stretching,
	capturable: Boolean,
) {
	val player = playerOf(surface)
	val sink = surface.sink

	if (player == null && sink != null) {
		// The measured size goes to the engine on every layout pass, and it is
		// what caps the ladder — an engine rendering into a buffer has no view
		// to measure itself against. Compose reports layout in device pixels
		// already, so there is no density factor to apply the way the web
		// multiplies by devicePixelRatio.
		FrameCanvas(
			frame = sink.frame.value,
			version = sink.version,
			modifier =
				modifier.onSizeChanged { size ->
					surface.backend?.surfaceSize(size.width, size.height)
				},
			scale = contentScaleOf(stretching),
		)
		return
	}

	// A view cannot change its surface type, so a new value gets a new view.
	key(capturable) {
		EngineView(surface, modifier, stretching, capturable)
	}
	FreshDecoderPerSurfaceType(player, capturable)
}

@Composable
private fun playerOf(surface: VideoSurface): ExoPlayer? {
	val activeExoPlayer = surface.activeExoPlayer
	return if (activeExoPlayer != null) activeExoPlayer.collectAsState().value else surface.exoPlayer
}

@Composable
private fun FreshDecoderPerSurfaceType(
	player: ExoPlayer?,
	capturable: Boolean,
) {
	var decodesFor by remember(player) { mutableStateOf(capturable) }
	LaunchedEffect(player, capturable) {
		if (decodesFor != capturable) player?.let(::renewVideoDecoder)
		decodesFor = capturable
	}
}

@Composable
private fun EngineView(
	surface: VideoSurface,
	modifier: Modifier,
	stretching: Stretching,
	capturable: Boolean,
) {
	val player = playerOf(surface)
	val binding = remember { HandshakeBinding() }
	AndroidView(
		modifier = modifier,
		factory = { context ->
			playerViewIn(context, capturable).apply {
				// The library draws the video and nothing else. Media3's own
				// controller would be a second set of controls fighting the
				// one above it, and an app replacing this view's chrome would
				// have to find and disable it.
				useController = false
				resizeMode = resizeModeOf(stretching)
				// PlayerView keeps an opaque black shutter over the video and
				// lifts it when ITS OWN output reports a frame. That is a
				// different signal from the engine's, and when the two disagree
				// the result is the exact report: firstFrame fired, the engine
				// listed three audio tracks, six subtitles and nine rungs, and
				// the screen stayed black. A transparent shutter cannot hide a
				// picture that is being decoded.
				setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
				this.player = player
				binding.bind(this, surface.backend)
				redrawOnceLaidOut()
			}
		},
		// Re-attached rather than rebuilt: a recomposition that dropped the
		// view would tear down the output and restart the video.
		update = { view ->
			view.player = player
			view.resizeMode = resizeModeOf(stretching)
			view.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
		},
		onRelease = { view ->
			binding.release(view)
			view.player = null
		},
	)
}

private fun playerViewIn(
	context: Context,
	capturable: Boolean,
): PlayerView =
	if (capturable) {
		LayoutInflater
			.from(context)
			.inflate(R.layout.nomercy_capturable_player_view, null)
			.findViewById(R.id.nomercy_capturable_player_view)
	} else {
		PlayerView(context)
	}

// A SurfaceView makes its surface in a draw pass after its layout. Compose may lay it out
// too late for the current pass, and a playing video asks for no other: the screen stays black.
internal fun View.redrawOnceLaidOut() {
	post(::invalidate)
}

// Hands the wake lock the view, and the display handshake the Surface the film is
// drawn on. release() takes both back, and removes the holder callback it added.
internal class HandshakeBinding {
	private var holder: SurfaceHolder? = null
	private var callback: SurfaceHolder.Callback? = null
	private var backend: ExoPlayerVideoBackend? = null

	fun bind(
		view: PlayerView,
		video: VideoBackend?,
	) {
		release(view)
		AndroidScreenWakeLock.shared.attach(view)
		backend =
			when (video) {
				is ExoPlayerVideoBackend -> video
				else -> null
			}
		val drawn: View? = view.videoSurfaceView
		if (drawn !is SurfaceView) return
		val window: Window? = windowOf(view.context)
		val created = SurfaceCallback(window)
		holder = drawn.holder
		callback = created
		drawn.holder.addCallback(created)
		if (drawn.holder.surface.isValid) backend?.attachVideoSurface(drawn.holder.surface, window)
	}

	fun release(view: PlayerView) {
		callback?.let { holder?.removeCallback(it) }
		holder = null
		callback = null
		backend?.attachVideoSurface(null, null)
		backend = null
		AndroidScreenWakeLock.shared.detach(view)
	}

	private inner class SurfaceCallback(
		private val window: Window?,
	) : SurfaceHolder.Callback {
		override fun surfaceCreated(holder: SurfaceHolder) {
			backend?.attachVideoSurface(holder.surface, window)
		}

		override fun surfaceChanged(
			holder: SurfaceHolder,
			format: Int,
			width: Int,
			height: Int,
		) = Unit

		override fun surfaceDestroyed(holder: SurfaceHolder) {
			backend?.attachVideoSurface(null, null)
		}
	}
}

// The Activity's window, found by unwrapping the Context the view was built with.
internal tailrec fun windowOf(context: Context): Window? =
	when (context) {
		is Activity -> context.window
		is ContextWrapper -> windowOf(context.baseContext)
		else -> null
	}

// The web's object-fit values, as Media3 spells them.
//
// FIT is contain, FILL is fill, ZOOM is cover. `none` has no counterpart — a
// PlayerView always scales — so it lands on FIT, which is the value that alters
// the picture least.
private fun resizeModeOf(stretching: Stretching): Int =
	when (stretching) {
		Stretching.Uniform, Stretching.None -> AspectRatioFrameLayout.RESIZE_MODE_FIT
		Stretching.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
		Stretching.ExactFit -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
	}

// The same values as Compose spells them, for the engine that has no view to
// hand them to. None draws the frame at its own size rather than scaling it.
private fun contentScaleOf(stretching: Stretching): ContentScale =
	when (stretching) {
		Stretching.Uniform -> ContentScale.Fit
		Stretching.None -> ContentScale.None
		Stretching.Fill -> ContentScale.FillBounds
		Stretching.ExactFit -> ContentScale.Crop
	}
