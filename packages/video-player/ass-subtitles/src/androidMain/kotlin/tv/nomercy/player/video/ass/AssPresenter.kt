// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import kotlin.concurrent.withLock

/**
 * Hands GL the subtitles of a picture. GL waits for the exact ones, until waiting would hold up
 * the video: then the worker draws and GL keeps the last ones until the next are due.
 */
@OptIn(UnstableApi::class)
internal class AssPresenter(
	private val frames: AssVideoEffect,
	private val preview: AssPreview,
	private val picture: AssOverlayPicture,
	private val hints: AssFrameHints,
	private val pace: AssDrawPace,
) {
	private var shownUs: Long? = null
	private var shownEpoch: Any? = null

	/** Null leaves the last subtitles on screen. */
	fun <T : Any> present(
		us: Long,
		consume: (IntArray?) -> T,
	): T? = if (keepsVideoMoving()) presentReady(us, consume) else presentExact(us, consume)

	// A paused, seeked or changed picture always gets the subtitles of its own time.
	private fun keepsVideoMoving(): Boolean {
		val playsOn = preview.playing && shownEpoch === preview.generation
		return pace.late && playsOn && picture.ownsFrames(frames.owner) && hints.waiting()
	}

	private fun <T : Any> presentReady(
		us: Long,
		consume: (IntArray?) -> T,
	): T? {
		if (!frames.lock.tryLock()) return null
		try {
			val fresh = picture.readyUs?.takeIf { it <= us && it != shownUs }
			val result = if (fresh != null) consume(picture.pixels) else null
			if (fresh != null) shownUs = fresh
			hints.consume(us)
			return result
		} finally {
			frames.lock.unlock()
		}
	}

	// A flush, seek or track change may invalidate any hint, so this asks for
	// the original media PTS and never takes the nearest ready image.
	private fun <T : Any> presentExact(
		us: Long,
		consume: (IntArray?) -> T,
	): T =
		pace.whileVideoWaits(us) {
			frames.lock.withLock {
				val hit = picture.canReuse(us)
				picture.render(us)
				val result = consume(picture.pixels)
				picture.directEpoch(us)?.let { preview.drawn(us, it, hit) }
				shownUs = picture.preparedUs
				shownEpoch = preview.generation
				hints.consume(us)
				result
			}
		}
}
