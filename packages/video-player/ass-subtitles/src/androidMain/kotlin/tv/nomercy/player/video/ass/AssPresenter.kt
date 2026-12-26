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
import java.util.concurrent.TimeUnit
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
	): T? {
		if (!playsOn()) return presentExact(us, consume)
		val changed = frames.changed
		if (changed) pace.outOfTime()
		return when {
			changed || pace.late -> presentReady(us, consume)
			picture.ownsFrames(frames.owner) -> presentInTime(us, consume)
			else -> presentExact(us, consume)
		}
	}

	// A paused or seeked picture always gets the subtitles of its own time.
	private fun playsOn(): Boolean {
		val samePlayback = preview.playing && shownEpoch === preview.generation
		return samePlayback && hints.waiting()
	}

	// The worker can be busy with a sign that takes many frames to draw for the first time.
	private fun <T : Any> presentInTime(
		us: Long,
		consume: (IntArray?) -> T,
	): T? =
		pace.whileVideoWaits(us) {
			if (frames.lock.tryLock(pace.patienceNanos, TimeUnit.NANOSECONDS)) {
				try {
					drawExact(us, consume)
				} finally {
					frames.lock.unlock()
				}
			} else {
				pace.outOfTime()
				null
			}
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
	): T = pace.whileVideoWaits(us) { frames.lock.withLock { drawExact(us, consume) } }

	private fun <T : Any> drawExact(
		us: Long,
		consume: (IntArray?) -> T,
	): T {
		val hit = picture.canReuse(us)
		picture.render(us)
		val result = consume(picture.pixels)
		picture.directEpoch(us)?.let { preview.drawn(us, it, hit) }
		shownUs = picture.preparedUs
		shownEpoch = preview.generation
		hints.consume(us)
		return result
	}
}
