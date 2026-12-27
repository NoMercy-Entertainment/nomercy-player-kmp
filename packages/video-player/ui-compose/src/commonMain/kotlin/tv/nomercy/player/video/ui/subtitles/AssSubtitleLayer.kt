// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import tv.nomercy.libass.AssFrameCompositor
import tv.nomercy.libass.AssRenderer
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.ui.chrome.rememberFirstFrameShown

/**
 * Draws what libass rasterized.
 *
 * ASS is not text with a colour — it is positioned, rotated, faded,
 * karaoke-timed drawing with its own layout engine — so the cue arrives as
 * images with positions rather than as a string a chrome can style.
 *
 * libass maps the script coordinates and font sizes onto the displayed video
 * rectangle. The same mapping applies to embedded fonts and fallback glyphs.
 *
 * [positionMs] is read on every poll rather than passed as a value, so the
 * layer does not recompose sixty times a second to follow the playhead.
 *
 * [contentDescription] is for the consumer that has the plain-text line as
 * well. Nothing here can read the picture back into words, and a screen reader
 * meeting an undescribed image gets nothing at all.
 */
@Composable
public fun AssSubtitleLayer(
	renderer: AssRenderer,
	positionMs: () -> Long,
	modifier: Modifier = Modifier,
	contentDescription: String? = null,
	/** Kept for source compatibility. ASS/SSA styles and inline tags own the font size. */
	@Suppress("UNUSED_PARAMETER") subtitleStyle: SubtitleStyle = SubtitleStyle(),
	/** When set, nothing renders until this player shows its first frame. */
	player: NMVideoPlayer? = null,
	/** When set, a frame announcement drives each render instead of the polling loop. */
	frames: AssFrameSource? = null,
	/** How the picture is painted in the pane; the cues follow the painted picture. */
	stretching: Stretching = Stretching.Uniform,
) {
	var surface: IntSize by remember { mutableStateOf(IntSize.Zero) }
	var frame: PublishedOverlay? by remember(renderer, frames) { mutableStateOf(null) }

	// Which published picture this composition is showing. Captured with its frame:
	// the draw phase runs later, and by then the surface has published more.
	var shown: Int by remember { mutableIntStateOf(0) }

	// One for the life of the layer: a new full-screen buffer per frame cost more
	// than libass spent on the glyphs in it.
	val drawing: AssDrawing = remember { AssDrawing(AssFrameCompositor(), AssPictureSurface()) }

	val painted = remember { MutableStateFlow(0) }

	val ready: Boolean = player == null || rememberFirstFrameShown(player)

	val hasSurface: Boolean = surface.width > 0 && surface.height > 0

	LaunchedEffect(renderer, player) { player?.let { renderer.followVideoSize(drawing, it.videoSize) } }

	LaunchedEffect(renderer, surface, stretching, ready, frames, player) {
		if (ready && hasSurface) {
			val waitForDraw: (suspend () -> Unit)? =
				if (drawing.picture.reusesBitmaps) suspend { painted.awaitSerial(shown) } else null
			val feed =
				AssFeed(positionMs, frames, { player?.itemId() }, waitForDraw, stretching, { player?.videoSize?.value })
			renderer.drive(drawing, surface, feed) { drawn ->
				Snapshot.withMutableSnapshot {
					shown += 1
					frame = PublishedOverlay(shown, drawn)
				}
			}
		}
	}

	Box(
		modifier
			.fillMaxSize()
			.testTag(ASS_SUBTITLE_TAG)
			.onSizeChanged { measured: IntSize -> surface = measured },
	) {
		if (ready) {
			drawing.DisplayOverlay({ frame }, painted, stretching, contentDescription)
		}
	}
}

private suspend fun StateFlow<Int>.awaitSerial(published: Int) {
	first { it >= published }
}

private fun NMVideoPlayer.itemId(): Any? = stateFlow.value.item?.id

internal const val ASS_SUBTITLE_TAG = "nm-ass-subtitles"
