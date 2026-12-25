// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import androidx.annotation.OptIn
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.video.subtitles.AssRenderer

private const val MICROS_PER_MILLI = 1000L

// The one subtitle picture of an overlay: which PTS it holds, and how it was drawn.
// Every caller holds the lock on [frames].
@OptIn(UnstableApi::class)
internal class AssOverlayPicture(
	private val frames: AssVideoEffect,
	private val preview: AssPreview,
) {
	private val token = Any()
	var size: Size = Size.UNKNOWN
		private set
	private var image = AssOverlayTexture(size)
	var preparedUs: Long? = null
		private set
	private var preparedEpoch: Any? = null
	private val direct = AssDirectDraw(preview)
	var spareTexture: Boolean = false
	var allowMotionCache: Boolean = false
	val pixels: IntArray? get() = image.pixels
	val texture: Int get() = image.texture

	/** The time this picture was drawn for, while no seek or track change has outdated it. */
	val readyUs: Long?
		get() = preparedUs.takeIf { preparedEpoch === preview.generation && frames.owner === token }
	val hasPreparedMasks: Boolean get() = direct.surface?.hasPreparedMasks() == true

	fun ownsFrames(owner: Any?): Boolean = owner === token

	fun resize(videoSize: Size) {
		size = videoSize
		image = AssOverlayTexture(size)
	}

	fun releaseImage(): Unit = image.release()

	fun reset() {
		if (frames.owner === token) frames.invalidate()
		direct.drop()
		preparedUs = null
		size = Size.UNKNOWN
	}

	fun upload(): Int = image.upload(direct.surface, allowMotionCache)

	// The draw's epoch when [us] is on the direct surface, else null.
	fun directEpoch(us: Long): Any? = preparedEpoch.takeIf { direct.surface != null && preparedUs == us }

	fun cachePreview(us: Long): (() -> Long?)? =
		if (ownsFrames(frames.owner) && preparedUs == us) {
			direct.surface?.cachePreview(us / MICROS_PER_MILLI)
		} else {
			null
		}

	fun pausedPreview(
		pts: Long,
		rate: Float,
	): (() -> Long?)? = direct.surface?.pausedPreview(pts, rate) ?: cachePreview(pts)

	fun prepareAhead(pts: Long): (() -> Long?)? {
		render(pts)
		if (allowMotionCache && preparedUs == pts) direct.surface?.preparePackedUpload()
		return cachePreview(pts)
	}

	fun canReuse(us: Long): Boolean {
		val pts = preparedUs ?: return false
		val sameDraw = preparedEpoch === preview.generation && frames.owner === token
		val sameMillisecond = pts >= 0L && us >= 0L && pts / MICROS_PER_MILLI == us / MICROS_PER_MILLI
		val valid = sameDraw && sameMillisecond
		return valid && (direct.surface?.validPreview(frames.renderer) ?: (pts == us))
	}

	fun render(us: Long) {
		if (canReuse(us)) {
			preparedUs = us
			return
		}
		startEpoch()
		val renderer = frames.renderer
		val claimed = claim(renderer)
		if (!direct.draws(size, renderer)) {
			renderComposited(us, claimed)
			return
		}
		val surface =
			direct.surface ?: direct.create(size, spareTexture, allowMotionCache).also { image.resetFallback() }
		preparedUs = if (surface.prepare(renderer, us / MICROS_PER_MILLI)) us else null
	}

	private fun startEpoch() {
		val epoch = preview.generation
		if (preparedEpoch !== epoch) {
			direct.surface?.cancelReadAhead()
			preparedUs = null
		}
		preparedEpoch = epoch
	}

	private fun claim(renderer: AssRenderer?): Boolean {
		if (frames.owner === token) return false
		renderer?.frameSize(size.width, size.height)
		renderer?.storageSize(size.width, size.height)
		frames.owner = token
		return true
	}

	private fun renderComposited(
		us: Long,
		claimed: Boolean,
	) {
		if (direct.drop()) {
			preparedUs = null
			image.resetFallback()
		}
		preparedUs = if (image.renderFallback(frames, us, !claimed && preparedUs != null)) us else null
	}
}
