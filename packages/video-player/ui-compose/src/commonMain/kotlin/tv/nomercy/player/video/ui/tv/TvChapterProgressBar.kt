// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import tv.nomercy.player.video.tv.TvChapter
import tv.nomercy.player.video.tv.TvTransportState
import tv.nomercy.player.video.ui.chrome.scrubTarget

@Composable
internal fun DetachedProgress(
	state: TvTransportState,
	modifier: Modifier,
) {
	val theme = tvTheme
	val insets = modifier.fillMaxSize().padding(horizontal = theme.transport, vertical = theme.edge)
	Box(insets, Alignment.BottomCenter) {
		TvChapterProgressBar(state.timeSeconds, state.durationSeconds, state.chapters, Modifier.fillMaxWidth())
	}
}

@Composable
public fun TvChapterProgressBar(
	timeSeconds: Double,
	durationSeconds: Double,
	chapters: List<TvChapter>,
	modifier: Modifier = Modifier,
) {
	val theme = tvTheme
	val scene = LocalTvScene.current
	val progress = progressOf(timeSeconds, durationSeconds)
	val buffered = LocalTvFeedback.current.bufferedFraction.coerceIn(0f, 1f)
	val cuts = chapterCuts(chapters, durationSeconds)
	val track = if (cuts.isEmpty()) theme.track else theme.chapter
	Canvas(
		modifier =
			modifier
				.height(theme.icon)
				.testTag(TV_PROGRESS_TAG)
				.seekInput(scene, durationSeconds)
				.semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f) },
	) {
		val radius = theme.gap.toPx()
		val top = center.y - radius
		val thumb = size.width * progress
		val gap = theme.gap.toPx()
		var start = 0f
		for (end in cuts.sorted() + 1f) {
			val right = size.width * end - if (end < 1f) gap else 0f
			if (right > start) {
				val bounds = Rect(start, top, right, center.y + radius)
				val path = Path().apply { addRoundRect(RoundRect(bounds, CornerRadius(radius))) }
				clipPath(path) {
					drawRect(track)
					drawRect(theme.buffered, size = Size(size.width * buffered, size.height))
					drawRect(theme.secondary, size = Size(thumb, size.height))
				}
			}
			start = size.width * end
		}
		drawCircle(theme.foreground, theme.small.toPx(), Offset(thumb, center.y))
	}
}

private fun Modifier.seekInput(
	scene: TvScene?,
	duration: Double,
): Modifier {
	val callbacks = scene?.controller?.callbacks ?: return this
	return pointerInput(callbacks, duration) {
		detectTapGestures { point ->
			scrubTarget(point.x / size.width, duration)?.let { callbacks.seek(it.toFloat()) }
		}
	}.pointerInput(callbacks, duration) {
		var preview: Float? = null
		detectHorizontalDragGestures(
			onDragStart = { preview = null },
			onDragCancel = { callbacks.overrideTime(null) },
			onDragEnd = {
				preview?.let(callbacks::seek)
				callbacks.overrideTime(null)
			},
		) { change, _ ->
			preview = scrubTarget(change.position.x / size.width, duration)?.toFloat()
			callbacks.overrideTime(preview)
		}
	}
}

private fun chapterCuts(
	chapters: List<TvChapter>,
	duration: Double,
): List<Float> = chapters.map { progressOf(it.startSeconds, duration) }.filter { it > 0f && it < 1f }

private fun progressOf(
	seconds: Double,
	duration: Double,
): Float = if (duration <= 0.0) 0f else (seconds / duration).coerceIn(0.0, 1.0).toFloat()

internal const val TV_PROGRESS_TAG = "tv-progress-bar"
