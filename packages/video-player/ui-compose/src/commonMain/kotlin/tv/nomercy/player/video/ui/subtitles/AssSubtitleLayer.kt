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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.Stretching
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssFrameCompositor
import tv.nomercy.player.video.subtitles.AssImage
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize
import tv.nomercy.player.video.subtitles.AssSurfaceFrame
import tv.nomercy.player.video.ui.chrome.rememberFirstFrameShown
import kotlin.coroutines.coroutineContext
import kotlin.time.TimeSource

/**
 * Draws what libass rasterized.
 *
 * ASS is not text with a colour — it is positioned, rotated, faded,
 * karaoke-timed drawing with its own layout engine — so the cue arrives as
 * images with positions rather than as a string a chrome can style.
 *
 * Rasterized at the resolution the track was authored against and scaled to
 * the overlay, rather than rasterized at the overlay's own size. Drawing
 * straight into a small overlay keeps the text proportional but not the
 * outlines, shadows and blur around it, and a cue in a windowed player comes
 * out thick and blobby with nothing reporting a problem.
 *
 * [positionMs] is read on every poll rather than passed as a value, so the
 * layer does not recompose sixty times a second to follow the playhead.
 *
 * [contentDescription] is for the consumer that has the plain-text line as
 * well. Nothing here can read the picture back into words, and a screen reader
 * meeting an undescribed image gets nothing at all.
 */
@Suppress("LongMethod")
@Composable
public fun AssSubtitleLayer(
	renderer: AssRenderer,
	positionMs: () -> Long,
	modifier: Modifier = Modifier,
	contentDescription: String? = null,
	/** The viewer's caption styling. Only the size reaches libass; see [AssRenderer.fontScale]. */
	subtitleStyle: SubtitleStyle = SubtitleStyle(),
	/** When set, nothing renders until this player shows its first frame. */
	player: NMVideoPlayer? = null,
	/** When set, a frame announcement drives each render instead of the polling loop. */
	frames: AssFrameSource? = null,
	/** How the picture is painted in the pane; the cues follow the painted picture. */
	stretching: Stretching = Stretching.Uniform,
) {
	var surface: IntSize by remember { mutableStateOf(IntSize.Zero) }
	var frame: PublishedOverlay? by remember(renderer, frames) { mutableStateOf(null) }

	// Which published picture this composition is showing. Counted here rather
	// than read off the surface because the number has to be captured with the
	// frame it belongs to: the draw phase runs later, and by then the surface
	// has published more.
	var shown: Int by remember { mutableIntStateOf(0) }

	// One compositor for the life of the layer, holding the buffers it draws
	// into. A fresh eight-megabyte surface per frame was costing more than
	// libass spent rasterising the glyphs that go on it.
	val drawing: AssDrawing = remember { AssDrawing(AssFrameCompositor(), AssPictureSurface()) }

	// Read by the loop on every pass rather than keyed on, so a size picked in
	// the menu reaches libass without tearing the loop down.
	val wantedScale: Double by rememberUpdatedState(subtitleStyle.fontSize / PERCENT)

	val painted = remember { MutableStateFlow(0) }

	val ready: Boolean = player == null || rememberFirstFrameShown(player)

	val hasSurface: Boolean = surface.width > 0 && surface.height > 0

	LaunchedEffect(renderer, surface, ready, frames, player) {
		if (ready && hasSurface) {
			val waitForDraw: (suspend () -> Unit)? =
				if (drawing.picture.reusesBitmaps) {
					{
						val published: Int = shown
						painted.first { it >= published }
					}
				} else {
					null
				}
			val feed =
				AssFeed(positionMs, frames, {
					player
						?.stateFlow
						?.value
						?.item
						?.id
				}, waitForDraw) { wantedScale }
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

/**
 * The rasterising loop, off the composition thread.
 *
 * Lifted out of the LaunchedEffect body so the composable reads as what it is —
 * a surface, a frame and a loop that fills it — rather than eighty lines of
 * pacing rationale between the two.
 */
private suspend fun AssRenderer.rasterise(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	onFrame: (AssOverlay) -> Unit,
) {
	var frameClock: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()
	var target: IntSize = IntSize.Zero
	var appliedScale: Double? = null
	var repaint = false
	val watch = ItemWatch(feed.itemKey)

	while (coroutineContext.isActive) {
		// Re-asked rather than set once, because the size to draw at is
		// the TRACK's, and the track arrives after the layer does. A
		// frame size fixed on the first composition is the overlay's
		// size forever, and the overlay is usually smaller than the
		// video.
		val next: IntSize = rasterSize(storageSize(), surface)
		if (next != target) {
			target = next
			// Sizing is native work too, and it happens on every resize.
			withContext(Dispatchers.Default) { drawing.turn.withLock { frameSize(target.width, target.height) } }
		}

		// The viewer's size, on the same loop and lock as sizing. libass calls a
		// held cue "unchanged" after a setting moves, so the next frame is drawn
		// whatever it answers; that is also what makes a paused video follow.
		val scale: Double = feed.wantedScale().coerceAtLeast(MIN_FONT_SCALE)
		if (scale != appliedScale) {
			appliedScale = scale
			repaint = true
			withContext(Dispatchers.Default) { drawing.turn.withLock { fontScale(scale) } }
		}

		// On the composition thread, not inside the block below: an engine's
		// own position is main-thread-only, so reading it there forced the
		// consumer to pass a cached snapshot and cues landed frames late.
		// Handed to libass as is: the host gives the time of the frame on screen.
		val now: Long = feed.positionMs()

		// Rasterising OFF the composition thread, which is the whole
		// point of this line.
		//
		// A LaunchedEffect body runs on the main dispatcher, so this
		// loop was calling into libass — glyph shaping, blending and a
		// full-surface bitmap copy — on the thread Compose recomposes
		// and handles input on. Every poll blocked the frame it was
		// trying to draw into, which reads as a player that is slow and
		// sluggish everywhere, not as a subtitle layer that is
		// expensive. The scheduler's skipping already keeps the number
		// of renders low; where they run is a separate question and it
		// was answered wrong.
		//
		// Only the finished overlay crosses back, and the state
		// write lands on the main thread where composition expects it.
		// NonCancellable, with the publish inside: libass reports a change once,
		// so a frame a restart dropped left the old cue up until the player closed.
		// Only a NEW picture is published; null means "keep what is on screen".
		val clear: Boolean = watch.changed()
		val drawn: AssOverlay? =
			withContext(NonCancellable + Dispatchers.Default) {
				drawing.turn.withLock {
					nextPicture(this@rasterise, drawing, now, target, repaint, clear)?.also(onFrame)
				}
			}
		repaint = repaintAfter(repaint, clear, drawn)

		// Paced by the display, not by a timer.
		//
		// This was delay(42), which is twenty-four updates a second no
		// matter what the screen is doing, and a subtitle that MOVES —
		// a karaoke wipe, a \move sign, a fade — steps rather than
		// slides at that rate. On a 120Hz panel it is one update per
		// five frames.
		//
		// withFrameNanos resumes on the frame the toolkit is about to
		// draw, so a moving cue advances once per drawn frame and a
		// still one costs nothing, because the renderer answers null
		// for a frame that has not changed. It also self-limits: if a
		// frame ever costs more than the budget the loop simply misses
		// the next callback instead of queueing work behind itself,
		// which a fixed delay does.
		//
		// Affordable now and not before. Compositing a frame of the
		// densest track measured 14ms when this was written and 3.5ms
		// after the compositor was rewritten; at 14ms per frame asking
		// for display rate would have been asking for a stall.
		// Display rate, with a floor of its own.
		//
		// withFrameNanos is supposed to pace this: resume on the frame
		// the toolkit is about to draw, so a moving cue advances once
		// per drawn frame and a still one costs nothing. On a window
		// that is not presenting it does not throttle at all — measured
		// at 500-600 iterations a second, each hopping to
		// Dispatchers.Default to rasterise a subtitle nobody can see
		// ten times per displayed frame. The process burned four and a
		// half cores and the UI thread starved: a window that responds,
		// paints nothing, and reports its playhead ticking hundreds of
		// times a second.
		//
		// So the loop keeps its own floor. Nothing is gained by
		// rasterising faster than a panel can show — 60Hz is already
		// more than a karaoke wipe needs — and a pacing primitive that
		// silently stops pacing must not be the only thing standing
		// between an overlay and every core on the machine.
		val elapsed: Long = frameClock.elapsedNow().inWholeMilliseconds
		if (elapsed < FRAME_FLOOR_MS) delay(FRAME_FLOOR_MS - elapsed)
		frameClock = TimeSource.Monotonic.markNow()

		withFrameNanos { it }
	}
}

// Renders once per announced frame, for that frame's own time, and shows the
// picture at that frame's release. With no announcement (a paused video, the
// seek gap) it holds the last frame's time, so nothing is rendered for a guess.
internal suspend fun AssRenderer.drive(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	onFrame: (AssOverlay) -> Unit,
) {
	if (feed.frames != null) {
		rasteriseOnFrames(drawing, surface, feed, onFrame)
	} else {
		rasterise(drawing, surface, feed, onFrame)
	}
}

private suspend fun AssRenderer.rasteriseOnFrames(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	onFrame: (AssOverlay) -> Unit,
) {
	val frames: AssFrameSource = feed.frames ?: return
	val geometry = Geometry()
	var held: Long? = null
	val watch = ItemWatch(feed.itemKey)

	withContext(Dispatchers.Default) {
		val rendered = pictureQueue(feed, frames, onFrame)
		val reader = FrameReader(this, frames)
		while (coroutineContext.isActive) {
			val tick = reader.poll()
			held = tick?.timeMs ?: held

			syncGeometry(drawing, surface, feed, geometry)

			val clear: Boolean = watch.changed()
			held = held.takeUnless { clear }

			val timeMs: Long = held ?: feed.positionMs()
			val drawn: AssOverlay? =
				withContext(NonCancellable + Dispatchers.Default) {
					drawing.turn.withLock {
						nextPicture(this@rasteriseOnFrames, drawing, timeMs, geometry.target, geometry.repaint, clear)
					}
				}
			geometry.repaint = repaintAfter(geometry.repaint, clear, drawn)
			if (drawn == null) continue
			val picture = RenderedPicture(tick, drawn)
			if (rendered != null) {
				rendered.send(picture)
			} else {
				val latest = prepareForDisplay(drawing, geometry, frames, picture)
				if (latest !== picture) held = latest.tick?.timeMs
				onFrame(latest.overlay)
				feed.awaitPainted?.invoke()
			}
		}
	}
}

// Keep a single in-flight read across idle polls. Cancelling next() at that
// boundary could discard a frame already removed from the decoder queue.
private class FrameReader(
	private val scope: CoroutineScope,
	private val frames: AssFrameSource,
) {
	private var pending: Deferred<AssFrameTick>? = null

	suspend fun poll(): AssFrameTick? {
		val read = pending ?: scope.async(start = CoroutineStart.UNDISPATCHED) { frames.next() }
		val tick = withTimeoutOrNull(IDLE_POLL_MS) { read.await() }
		pending = if (tick == null) read else null
		return tick
	}
}

// A slow sign can miss its deadline and the replacement can itself cross
// a cut. Allow a second check for that cut, but bound the work so a decoder
// that is permanently faster than the renderer cannot starve the display.
private const val MAX_REPLACEMENTS = 2

private suspend fun AssRenderer.prepareForDisplay(
	drawing: AssDrawing,
	geometry: Geometry,
	frames: AssFrameSource,
	picture: RenderedPicture,
): RenderedPicture {
	// The outstanding next() owns the queue during a paused style refresh.
	val tick = picture.tick ?: return picture
	frames.awaitRelease(tick)
	if (frames !is AssFrameCatchUp) return picture
	var latest = picture
	var pendingBitmap = picture.overlay.bitmap != null
	var remaining = MAX_REPLACEMENTS
	while (remaining > 0) {
		remaining--
		val due = frames.pollDue() ?: break
		val replacement =
			drawing.turn.withLock {
				nextPicture(
					this, drawing, due.timeMs, geometry.target, geometry.repaint,
					replacePending = pendingBitmap,
				)
			}
		geometry.repaint = repaintAfter(geometry.repaint, false, replacement)
		// An unchanged cue refers to the unpublished render, not the older
		// bitmap on screen. An intervening clear does not free the front slot.
		pendingBitmap = pendingBitmap || replacement?.bitmap != null
		latest = RenderedPicture(due, replacement ?: latest.overlay)
		frames.awaitRelease(due)
	}
	return latest
}

// A separate consumer lets the renderer prepare the next picture while a
// previous one awaits release. Android reuses two mutable bitmaps and needs
// the producer to wait for Compose to paint before using either slot again.
private fun CoroutineScope.pictureQueue(
	feed: AssFeed,
	frames: AssFrameSource,
	onFrame: (AssOverlay) -> Unit,
): Channel<RenderedPicture>? {
	if (feed.awaitPainted != null) return null
	val queue = Channel<RenderedPicture>(RENDERED_DEPTH)
	launch {
		for (picture in queue) {
			picture.tick?.let { frames.awaitRelease(it) }
			onFrame(picture.overlay)
		}
	}
	return queue
}

// True once per change of the item key the loop is watching.
internal class ItemWatch(
	private val key: () -> Any?,
) {
	private var last: Any? = key()

	fun changed(): Boolean {
		val now: Any? = key()
		val moved: Boolean = now != last
		last = now
		return moved
	}
}

// A clear always repaints the next frame; otherwise a repaint stays owed until one is drawn.
internal fun repaintAfter(
	repaint: Boolean,
	clear: Boolean,
	drawn: Any?,
): Boolean = clear || (repaint && drawn == null)

// A picture and the frame it was rendered for; no tick means show it at once.
private class RenderedPicture(
	val tick: AssFrameTick?,
	val overlay: AssOverlay,
)

// What the loop has told libass so far: the frame size and the viewer's text scale.
private class Geometry {
	var target: IntSize = IntSize.Zero
	var appliedScale: Double? = null
	var repaint: Boolean = false
}

private suspend fun AssRenderer.syncGeometry(
	drawing: AssDrawing,
	surface: IntSize,
	feed: AssFeed,
	geometry: Geometry,
) {
	val next: IntSize = rasterSize(storageSize(), surface)
	if (next != geometry.target) {
		geometry.target = next
		withContext(Dispatchers.Default) { drawing.turn.withLock { frameSize(next.width, next.height) } }
	}
	val scale: Double = feed.wantedScale().coerceAtLeast(MIN_FONT_SCALE)
	if (scale != geometry.appliedScale) {
		geometry.appliedScale = scale
		geometry.repaint = true
		withContext(Dispatchers.Default) { drawing.turn.withLock { fontScale(scale) } }
	}
}

// What the loop reads from outside on every pass: where the video is, and how
// big the viewer wants the text. Read, never captured, so a seek or a size picked
// in the menu reaches the next frame without restarting the loop.
internal class AssFeed(
	val positionMs: () -> Long,
	val frames: AssFrameSource?,
	val itemKey: () -> Any? = { null },
	val awaitPainted: (suspend () -> Unit)? = null,
	val wantedScale: () -> Double,
)

// Null means "keep what is on screen". The renderer answers null for a frame
// that has not changed, which is most of them — a static line held for four
// seconds is one render and ninety-five identical ones nobody should pay for.
@Suppress("ReturnCount")
internal suspend fun nextPicture(
	renderer: AssRenderer,
	drawing: AssDrawing,
	timeMs: Long,
	target: IntSize,
	repaint: Boolean = false,
	clear: Boolean = false,
	replacePending: Boolean = false,
): AssOverlay? {
	// A new item drops the old picture; "unchanged" would keep it on screen.
	if (clear) {
		drawing.cleared = false
		return blank(drawing, target)
	}
	// Null from render() means "nothing changed", and the caller keeps what it
	// has — right for a still cue, wrong for no cue at all. One value carried
	// both answers, so a track that had been torn down left its last rasterised
	// frame painted forever: measured on the desktop testbed with Rail Wars'
	// lyrics sitting over No-Rin's opening while it loaded.
	//
	// hasTrack() is the third answer. No track composites to a transparent
	// frame, because the layer has no way to say "draw nothing" other than by
	// drawing nothing.
	val frame: AssFrame =
		renderer.render(timeMs)
			?: return if (renderer.hasTrack()) null else blank(drawing, target)
	// [repaint] draws the images libass handed back even though it called them
	// unchanged. Not when there are none: that is also the answer for a frame
	// skipped while a track switch held the renderer, and drawing it would wipe
	// a cue that is still due.
	val forced: Boolean = repaint && frame.images.isNotEmpty()
	if (!frame.changed && !forced) return null

	drawing.cleared = false
	return drawing.composite(frame.images, target, replacePending)
}

// Nothing, drawn once. Every tick without a track drew a new full-screen empty frame.
private suspend fun blank(
	drawing: AssDrawing,
	target: IntSize,
): AssOverlay? {
	if (drawing.cleared) return null
	drawing.cleared = true
	return drawing.composite(emptyList(), target, false)
}

// The two things that turn libass images into a bitmap, held together for the
// life of the layer: the compositor owns the pixel buffers and the surface owns
// the toolkit's copy of them, and neither is any use without the other.
internal class AssDrawing(
	val compositor: AssFrameCompositor,
	val picture: AssPictureSurface,
) {
	private val viewport = AssViewport()

	suspend fun composite(
		images: List<AssImage>,
		target: IntSize,
		replacePending: Boolean,
	): AssOverlay {
		val crop = picture.reusesBitmaps
		val runs = if (crop) viewport.fit(images, target) else images
		// A cut must not wait for a full transparent bitmap copy and GPU upload.
		if (crop && runs.isEmpty()) return AssOverlay(null, target)
		val size = if (crop) viewport.size else target
		val frame: AssSurfaceFrame = compositor.renderParallel(runs, size.width, size.height)
		val bitmap = picture.bitmap(frame, size.width, size.height, replacePending)
		return AssOverlay(bitmap, target, viewport.origin)
	}

	// True while the last picture published is the empty one.
	var cleared: Boolean = false

	// Held for the whole of one frame, sizing included.
	//
	// The loop below is keyed on the surface, so a resize starts a second one
	// while the first is still inside a blend — cancellation only lands at the
	// next suspension point, and a blend has none. Both then drove the same
	// compositor through its resize and the phone died on an index into buffers
	// one of them had not finished replacing.
	//
	// Uncontended for every frame but those, which is what the compositor's own
	// "no lock, there is no second caller" note assumed and was wrong about.
	val turn: Mutex = Mutex()
}

// How big to rasterize, given what the track was authored against.
//
// The track's own space when there is one, so borders, shadows and blur come
// out at the proportions the author drew them at. Capped, because a 4K track in
// a thumbnail-sized overlay would rasterize eight million pixels a frame to be
// scaled into a few hundred thousand; the cap costs sharpness the display
// cannot show anyway.
//
// The SURFACE decides the raster, not the script.
//
// This used the script's own PlayRes — so a track authored at 1280x720 was
// rasterised at 1280x720 and then stretched over a 1080p pane, and the text
// came out soft. Reported as "the subtitle looks like 720p", which is exactly
// what it was.
//
// The mistake was reading PlayRes as a resolution. It is a COORDINATE SPACE:
// the numbers a script's positions, margins and font sizes are expressed in.
// libass takes that separately as the storage size and scales the layout onto
// whatever frame it is given, and glyphs are outlines — rasterising them larger
// produces real detail rather than invented detail, which is the opposite of
// what upscaling a bitmap does.
//
// So: storage stays the script's PlayRes (see NativeAssRenderer.applySize) and
// the frame is the surface, capped so a 4K pane does not cost eight million
// pixels a frame for a line of text.
internal fun rasterSize(
	source: AssSize?,
	surface: IntSize,
	stretching: Stretching = Stretching.Uniform,
): IntSize {
	// Before the pane has been measured there is nothing to fit into, so the
	// track's own space stands in — it is the only size known at that point.
	val space: AssSize = source?.takeIf { it.width > 0 && it.height > 0 } ?: return surface

	// The subtitle box is the painted picture clipped to the pane. Crop and
	// stretch paint past or across the pane; native size is clipped when larger.
	return when {
		surface.width <= 0 || surface.height <= 0 -> IntSize(space.width, space.height)
		stretching == Stretching.Fill || stretching == Stretching.ExactFit -> surface
		stretching == Stretching.None -> nativeBox(space, surface)
		else -> fittedBox(space, surface)
	}
}

private fun nativeBox(
	space: AssSize,
	surface: IntSize,
): IntSize {
	val inside: Boolean = space.width <= surface.width && space.height <= surface.height
	return if (inside) IntSize(space.width, space.height) else surface
}

private fun fittedBox(
	space: AssSize,
	surface: IntSize,
): IntSize {
	// The video's BOX, in screen pixels: the script's aspect, as large as fits.
	//
	// Both halves matter and each was shipped alone. Rasterising at the script's
	// own PlayRes keeps the geometry right and comes out soft — a 1280x720
	// script stretched over a 1080p pane, which Stoney read immediately as
	// "like 720p instead of 1080p". Rasterising at the whole surface is sharp
	// and puts the cues in the wrong place: a 16:9 script laid out over a 9:20
	// portrait pane sends a positioned sign into the letterbox above the picture
	// and the dialogue below it, which is what his phone showed.
	//
	// The web has never had either problem because it maps the overlay onto the
	// video's displayed rect. This is that rect, and the ContentScale.Fit below
	// centres it exactly where the picture is.
	val scale: Double =
		minOf(
			surface.width.toDouble() / space.width.toDouble(),
			surface.height.toDouble() / space.height.toDouble(),
		)
	val fitted =
		IntSize(
			(space.width * scale).toInt().coerceAtLeast(1),
			(space.height * scale).toInt().coerceAtLeast(1),
		)

	// No ceiling. The box is already bounded by the pane, so a cap can only
	// ever throttle the one case where the panel HAS the pixels — a 4K display,
	// an ultrawide, whatever comes next. Stoney, on being told it capped at 4K:
	// "What 4k?? 16:9 only 4k or also 21:9 4k? Why cap if the device has the
	// rendering power????" Exactly right: 3840x2160 is one shape of one panel,
	// and the arithmetic above already refuses to ask for more pixels than are
	// on screen.
	return fitted
}

/**
 * Premultiplied ARGB pixels as the toolkit's own bitmap.
 *
 * A class rather than a function because the desktop has to keep something
 * between frames: Skia takes bytes and the compositor holds ints, and
 * converting the whole surface to find the band that changed cost more than
 * everything else in the frame together. Android keeps nothing and is a class
 * anyway, so the layer has one shape to hold rather than a function on one
 * platform and an object on the other.
 */
internal expect class AssPictureSurface() {
	val reusesBitmaps: Boolean

	fun bitmap(
		frame: AssSurfaceFrame,
		frameWidth: Int,
		frameHeight: Int,
		replacePending: Boolean = false,
	): ImageBitmap

	/**
	 * The canvas reporting that it has painted every picture up to [painted].
	 *
	 * A published picture cannot be freed on a guess. The ImageBitmap WRAPS the
	 * platform bitmap rather than copying it, so releasing one the composition
	 * still holds is a read of freed memory — which took this process down
	 * through skiko when the surface tried to reuse a slot instead. Compose
	 * offers no completion hook, so the draw phase says so itself and that is
	 * the only moment at which freeing is provably safe.
	 *
	 * Without it the surface holds every picture it has ever drawn: a native
	 * allocation per displayed frame, which the JVM heap does not account for
	 * and the collector therefore never runs for. `SkiaFrameSink` carries the
	 * same ledger for the video picture, for the same reason.
	 */
	fun painted(painted: Int)
}

internal const val ASS_SUBTITLE_TAG = "nm-ass-subtitles"

// One frame at 60Hz. A cue that moves is smooth at this rate and a still one
// costs nothing, because the renderer answers null for a frame that has not
// changed.
private const val FRAME_FLOOR_MS = 16L

// How long the frame-driven loop waits for an announcement before it looks at
// the viewer's size setting again; a paused video announces nothing.
private const val IDLE_POLL_MS = 100L

// Rendered pictures waiting for their release; about a second of frames at 24 fps.
private const val RENDERED_DEPTH = 32

// The style stores the size as a percentage, 100 being the track's own.
private const val PERCENT = 100.0

// A zero or negative scale would ask libass for text that cannot be drawn.
private const val MIN_FONT_SCALE = 0.1
