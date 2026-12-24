// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import android.opengl.Matrix
import androidx.annotation.OptIn
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.TextureOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import tv.nomercy.player.core.ports.VideoFramePreparation
import java.util.concurrent.Executor

// A paused picture is at most one 23.976 fps frame behind the decoder's next input.
private val PAUSED_STEP_US = 40_000L..43_000L

@OptIn(UnstableApi::class)
internal class VideoAssOverlay(
	private val frames: AssVideoEffect,
	private val worker: Executor = Dispatchers.Default.asExecutor(),
) : TextureOverlay(),
	VideoFramePreparation {
	val preview: AssPreview = AssPreview(frames, worker, this)
	private val picture = AssOverlayPicture(frames, preview)
	private val hints: AssFrameHints = AssFrameHints { worker.execute(::prepareNext) }
	private val flip = GlUtil.create4x4IdentityMatrix().also { Matrix.scaleM(it, 0, 1f, -1f, 1f) }

	var spareTexture: Boolean by picture::spareTexture
	var allowMotionCache: Boolean by picture::allowMotionCache
	val hasPreparedMasks: Boolean get() = picture.hasPreparedMasks

	fun clearHints(): Unit = hints.clear()

	fun ownsFrames(owner: Any? = frames.owner): Boolean = picture.ownsFrames(owner)

	fun cachePreview(us: Long): (() -> Long?)? = picture.cachePreview(us)

	fun pausedPreview(
		us: Long,
		rate: Float,
	): (() -> Long?)? {
		val pts = pausedPts(us) ?: return null
		picture.render(pts)
		if (picture.preparedUs != pts) return null
		preview.inputs.confirmPaused(us, pts)
		return picture.pausedPreview(pts, rate)
	}

	private fun pausedPts(us: Long): Long? {
		val ready = picture.size != Size.UNKNOWN && frames.renderer != null
		val foreign = frames.owner != null && !ownsFrames()
		if (!ready || foreign) return null
		val pts = picture.preparedUs ?: us
		return pts.takeIf { it == us || it - us in PAUSED_STEP_US }
	}

	override fun prepareFrame(presentationTimeUs: Long): Unit = hints.offer(presentationTimeUs)

	// Only the worker and GL acquire frames, and neither waits for the other
	// while holding the playback queue lock.
	private fun prepareNext() {
		val job =
			synchronized(frames) {
				val pts = hints.take()
				if (pts != null && picture.size != Size.UNKNOWN) picture.prepareAhead(pts) else null
			}
		job?.invoke()
	}

	override fun configure(videoSize: Size): Unit =
		synchronized(frames) {
			if (picture.size != videoSize) {
				// The codec can submit several frames before GL knows the size.
				// Keep those timestamps when replacing the texture.
				resetTexture()
				picture.resize(videoSize)
				hints.retry()
			}
		}

	override fun getVertexTransformation(presentationTimeUs: Long): FloatArray = flip

	override fun getTextureSize(presentationTimeUs: Long): Size = picture.size

	override fun getTextureId(presentationTimeUs: Long): Int = present(presentationTimeUs) { picture.upload() }

	// A flush, seek or track change may invalidate any hint. GL always asks
	// for the original media PTS and never displays the nearest ready image.
	internal fun <T> present(
		us: Long,
		consume: (IntArray?) -> T,
	): T =
		synchronized(frames) {
			val hit = picture.canReuse(us)
			picture.render(us)
			val result = consume(picture.pixels)
			picture.directEpoch(us)?.let { preview.drawn(us, it, hit) }
			hints.consume(us)
			result
		}

	private fun resetTexture() {
		picture.releaseImage()
		preview.cancel()
		picture.reset()
	}

	override fun release(): Unit =
		synchronized(frames) {
			hints.clear()
			resetTexture()
		}
}
