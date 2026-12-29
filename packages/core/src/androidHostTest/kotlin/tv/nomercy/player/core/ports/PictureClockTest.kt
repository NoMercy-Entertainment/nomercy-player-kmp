// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RenderersFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RENDERER_OFFSET_US = 1_000_000_000_000L

/** Reads samples the way a decoder would and keeps the time of the first one. */
@OptIn(UnstableApi::class)
private class FirstSample(
	private val type: Int,
) : BaseRenderer(type),
	RendererCapabilities {
	var timeUs: Long? = null
		private set

	private val holder = FormatHolder()
	private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

	override fun getName(): String = "first$type"

	override fun supportsFormat(format: Format): Int {
		val mine: Boolean =
			if (type == C.TRACK_TYPE_VIDEO) {
				MimeTypes.isVideo(format.sampleMimeType)
			} else {
				MimeTypes.isAudio(format.sampleMimeType)
			}
		return RendererCapabilities.create(if (mine) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE)
	}

	override fun supportsMixedMimeTypeAdaptation(): Int = RendererCapabilities.ADAPTIVE_SEAMLESS

	override fun render(
		positionUs: Long,
		elapsedRealtimeUs: Long,
	) {
		while (timeUs == null) {
			buffer.clear()
			val result: Int = readSource(holder, buffer, 0)
			if (result == C.RESULT_NOTHING_READ) return
			if (result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream) timeUs = buffer.timeUs - RENDERER_OFFSET_US
		}
	}

	override fun isReady(): Boolean = isSourceReady

	override fun isEnded(): Boolean = false
}

/** Opens the picture segments late, so the sound is there first, as on a slow line. */
@OptIn(UnstableApi::class)
private class LatePicture(
	private val inner: FileDataSource,
) : DataSource by inner {
	override fun open(dataSpec: DataSpec): Long {
		val name: String = dataSpec.uri.lastPathSegment.orEmpty()
		if (name.startsWith("video") && name.endsWith(".ts")) Thread.sleep(400)
		return inner.open(dataSpec)
	}
}

/**
 * Old encodes carry a sound playlist whose segment lengths are too long. The fixture is one: its first
 * sound segment claims 6.5 seconds and holds 4. The picture playlist is right.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PictureClockTest {
	@Test
	fun aResumeKeepsThePictureOnItsOwnTimelineWhenTheSoundArrivesFirst() {
		// 10 seconds in is the third picture segment, which the picture playlist starts at 8 seconds.
		assertEquals(8_000_000L, firstSampleUs("master.m3u8", startMs = 10_000L, type = C.TRACK_TYPE_VIDEO))
	}

	@Test
	fun aStreamWithoutAPictureDoesNotWaitForOne() {
		val began: Long = System.nanoTime()

		firstSampleUs("audio.m3u8", startMs = 0L, type = C.TRACK_TYPE_AUDIO)

		assert((System.nanoTime() - began) / 1_000_000 < PICTURE_CLOCK_WAIT_MS)
	}

	private fun firstSampleUs(
		playlist: String,
		startMs: Long,
		type: Int,
	): Long? {
		val renderers: List<FirstSample> = listOf(FirstSample(C.TRACK_TYPE_VIDEO), FirstSample(C.TRACK_TYPE_AUDIO))
		val player: ExoPlayer =
			ExoPlayer
				.Builder(
					ApplicationProvider.getApplicationContext(),
					RenderersFactory { _: Handler, _, _, _, _ -> renderers.toTypedArray() },
				).setMediaSourceFactory(
					mediaSourceFactory({ LatePicture(FileDataSource()) }, allowPendingSegments = true),
				).build()
		val file = File(checkNotNull(javaClass.getResource("/skewed-hls/$playlist")).toURI())
		player.setMediaItem(MediaItem.fromUri(file.toURI().toString()), startMs)
		player.prepare()
		val wanted: FirstSample = renderers.first { it.trackType == type }
		val deadline: Long = System.nanoTime() + 20_000_000_000L
		while (wanted.timeUs == null && System.nanoTime() < deadline) {
			ShadowSystemClock.advanceBy(Duration.ofMillis(20))
			shadowOf(Looper.getMainLooper()).idle()
			shadowOf(player.playbackLooper).idleFor(Duration.ofMillis(10))
			Thread.sleep(2)
		}
		player.release()
		return wanted.timeUs
	}
}
