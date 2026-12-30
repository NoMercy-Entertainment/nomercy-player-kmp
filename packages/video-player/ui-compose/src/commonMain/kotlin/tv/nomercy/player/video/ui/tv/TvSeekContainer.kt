// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import tv.nomercy.player.core.controllers.SKIP_SECONDS
import tv.nomercy.player.core.format.formatSeconds
import tv.nomercy.player.video.thumbnails.SpriteCue
import tv.nomercy.player.video.thumbnails.frameIndexAt
import tv.nomercy.player.video.tv.TvChromeCallbacks
import tv.nomercy.player.video.tv.TvTransportState
import tv.nomercy.player.video.ui.chrome.rememberChromeStrings
import tv.nomercy.player.video.ui.thumbnails.PreviewSprite
import tv.nomercy.player.video.ui.thumbnails.SpriteFramePreview

@Composable
public fun TvSeekContainer(
	state: TvTransportState,
	callbacks: TvChromeCallbacks,
	onCommit: (Float) -> Unit,
	onCancel: () -> Unit,
	modifier: Modifier = Modifier,
	sprite: PreviewSprite? = null,
	strings: TvChromeStrings = rememberChromeStrings(),
	focusRequester: FocusRequester = remember { FocusRequester() },
) {
	val strip: SeekStrip =
		remember(sprite, state.durationSeconds, state.seekStep) {
			SeekStrip(sprite?.frames.orEmpty(), state.durationSeconds, state.seekStep)
		}
	var cursor: SeekCursor by remember(sprite, state.timeSeconds) {
		mutableStateOf(strip.cursorAt(state.timeSeconds))
	}

	LaunchedEffect(Unit) { focusRequester.requestFocus() }

	BoxWithConstraints(
		contentAlignment = Alignment.BottomCenter,
		modifier =
			modifier
				.fillMaxWidth()
				.testTag(SEEK_TAG)
				.focusRequester(focusRequester)
				.onKeyEvent { event ->
					val pressed: SeekPress = pressFor(event.key, event.type, cursor, strip)
					cursor = pressed.cursor
					dispatch(pressed, callbacks, onCommit, onCancel)
					pressed.outcome != SeekOutcome.IGNORED
				}.focusable()
				.semantics { contentDescription = formatSeconds(cursor.seconds) },
	) {
		val timeline = PreviewTimes(state, cursor.seconds)
		SeekFilmstrip(
			sprite = sprite,
			times = timeline,
			label = strings.seekPreview,
			centrePadding = ((maxWidth - tvTheme.frame) / 2).coerceAtLeast(Dp.Hairline),
		)
	}
}

private class PreviewTimes(
	state: TvTransportState,
	private val position: Double,
) {
	private val duration = state.durationSeconds.coerceAtLeast(0.0)
	private val step = state.seekStep.takeIf { it.isFinite() && it > 0 } ?: SKIP_SECONDS
	val selected = (position / step).toInt().coerceAtLeast(0)
	val count = (duration / step).toInt().coerceIn(0, Int.MAX_VALUE - 1) + 1

	fun time(index: Int): Double = (position + (index - selected) * step).coerceIn(0.0, duration)
}

private fun dispatch(
	pressed: SeekPress,
	callbacks: TvChromeCallbacks,
	onCommit: (Float) -> Unit,
	onCancel: () -> Unit,
) {
	when (pressed.outcome) {
		SeekOutcome.MOVED -> callbacks.overrideTime(pressed.cursor.seconds.toFloat())
		SeekOutcome.COMMITTED -> onCommit(pressed.cursor.seconds.toFloat())
		SeekOutcome.CANCELLED -> onCancel()
		SeekOutcome.IGNORED -> Unit
	}
}

@Composable
private fun SeekFilmstrip(
	sprite: PreviewSprite?,
	times: PreviewTimes,
	label: String,
	centrePadding: Dp,
) {
	val selected = times.selected
	val listState: LazyListState = rememberLazyListState(initialFirstVisibleItemIndex = selected)
	val aspect = tvTheme.aspect

	LaunchedEffect(selected) { listState.animateScrollToItem(selected.coerceAtLeast(0)) }

	Box(contentAlignment = Alignment.BottomCenter, modifier = Modifier.fillMaxWidth()) {
		LazyRow(
			state = listState,
			modifier =
				Modifier
					.fillMaxWidth()
					.height(tvTheme.frame / aspect)
					.zIndex(STRIP_Z),
			contentPadding = PaddingValues(horizontal = centrePadding),
			horizontalArrangement = Arrangement.spacedBy(tvTheme.inset),
			userScrollEnabled = false,
		) {
			items(times.count) { index ->
				SeekFrame(sprite, times.time(index), index == selected, label)
			}
		}

		SeekRing(aspect)
	}
}

@Composable
private fun SeekFrame(
	sprite: PreviewSprite?,
	seconds: Double,
	selected: Boolean,
	label: String,
) {
	Box(
		contentAlignment = Alignment.Center,
		modifier =
			Modifier
				.width(tvTheme.frame)
				.aspectRatio(tvTheme.aspect)
				.scale(if (selected) tvTheme.selectedScale else UNSELECTED_SCALE)
				.background(tvTheme.background, RoundedCornerShape(tvTheme.small))
				.clip(RoundedCornerShape(tvTheme.small))
				.semantics { contentDescription = "$label ${formatSeconds(seconds)}" },
	) {
		if (sprite == null || sprite.frames.isEmpty()) {
			BasicText(formatSeconds(seconds), style = if (selected) tvTheme.selectedTime else tvTheme.previewTime)
		} else {
			SpriteFramePreview(sprite, seconds, Modifier.fillMaxSize(), tvTheme.frame)
		}
	}
}

@Composable
private fun SeekRing(aspect: Float) {
	val theme = tvTheme
	Canvas(
		modifier =
			Modifier
				.width(tvTheme.frame)
				.height(tvTheme.frame / aspect)
				.scale(theme.selectedScale)
				.zIndex(RING_Z),
	) {
		val stroke: Float = theme.gap.toPx()

		drawRoundRect(
			color = theme.ring,
			topLeft = Offset(stroke / 2, stroke / 2),
			size = Size(size.width - stroke, size.height - stroke),
			cornerRadius = CornerRadius(theme.medium.toPx()),
			style = Stroke(width = stroke),
		)
	}
}

internal fun pressFor(
	key: Key,
	type: KeyEventType,
	cursor: SeekCursor,
	strip: SeekStrip,
): SeekPress {
	if (type != KeyEventType.KeyDown) return SeekPress(cursor, SeekOutcome.IGNORED)

	return when (key) {
		Key.DirectionLeft -> SeekPress(strip.stepped(cursor, -1), SeekOutcome.MOVED)

		Key.DirectionRight -> SeekPress(strip.stepped(cursor, 1), SeekOutcome.MOVED)

		Key.DirectionCenter, Key.Enter -> SeekPress(cursor, SeekOutcome.COMMITTED)

		Key.DirectionUp, Key.DirectionDown, Key.Back, Key.Escape -> SeekPress(cursor, SeekOutcome.CANCELLED)

		else -> SeekPress(cursor, SeekOutcome.IGNORED)
	}
}

internal class SeekStrip(
	private val frames: List<SpriteCue>,
	private val durationSeconds: Double,
	private val seekStep: Double = SKIP_SECONDS,
) {
	internal fun stepped(
		cursor: SeekCursor,
		by: Int,
	): SeekCursor = cursorAt((cursor.seconds + by * seekStep).coerceIn(0.0, durationSeconds))

	internal fun cursorAt(seconds: Double): SeekCursor = SeekCursor(frameIndexAt(frames, seconds) ?: NO_FRAME, seconds)
}

internal data class SeekCursor(
	val index: Int,
	val seconds: Double,
)

internal data class SeekPress(
	val cursor: SeekCursor,
	val outcome: SeekOutcome,
)

internal enum class SeekOutcome { MOVED, COMMITTED, CANCELLED, IGNORED }

internal const val SEEK_TAG = "tv-seek-container"

private const val NO_FRAME = -1

private const val UNSELECTED_SCALE = 1.0f
private const val STRIP_Z = 5f
private const val RING_Z = 10f
