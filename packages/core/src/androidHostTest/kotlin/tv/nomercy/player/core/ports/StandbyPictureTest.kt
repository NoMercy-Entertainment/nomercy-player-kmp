// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.SurfaceInfo
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.VideoGraph
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl
import androidx.media3.exoplayer.video.VideoSink
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Media3's own release control and sink around a recorded graph. A picture rendered into a
 * graph without a surface is lost, and its slot in the two-picture replay cache never frees.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StandbyPictureTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val standbyOutput = Surface(SurfaceTexture(1))
	private val view = Surface(SurfaceTexture(2))
	private val graph = RecordedGraph()
	private val releaseControl = VideoFrameReleaseControl(context, KeepEveryFrame, JOINING_MS)
	private val wrapper =
		PlaybackVideoGraphWrapper
			.Builder(context, releaseControl)
			.setEnablePlaylistMode(true)
			.setVideoGraphFactory(graph.factory)
			.build()
			.apply { setTotalVideoInputCount(1) }
	private val sink: VideoSink = wrapper.getSink(0)

	// What the video renderer does with the surface the player hands it before it is enabled.
	private fun prepareStandby() {
		StandbySwap.outputFor(usesEffect = true, standbyOutput)?.let(releaseControl::setOutputSurface)
		sink.initialize(HD)
		sink.setVideoFrameMetadataListener { _, _, _, _ -> }
		sink.onInputStreamChanged(
			VideoSink.INPUT_TYPE_SURFACE,
			HD,
			0L,
			VideoSink.RELEASE_FIRST_FRAME_IMMEDIATELY,
			emptyList(),
		)
		wrapper.onOutputFrameAvailableForRendering(0L, false)
		sink.render(0L, 0L)
	}

	@Test
	fun thePreparedPictureIsReadyAndKeptForTheView() {
		prepareStandby()

		assertTrue(sink.isReady(true))
		assertEquals(0, graph.lost)

		sink.setOutputSurfaceInfo(view, Size(1920, 1080))
		sink.render(0L, 0L)

		assertEquals(1, graph.drawn)
	}

	@Test
	fun aPictureDueBeforeTheViewArrivesFreesItsSlot() {
		prepareStandby()
		sink.startRendering()
		sink.render(1_000L, 0L)
		wrapper.onOutputFrameAvailableForRendering(SECOND_PICTURE_US, false)
		sink.render(SECOND_PICTURE_US, 0L)

		assertEquals(0, graph.lost)
		assertEquals(2, graph.freed)

		sink.setOutputSurfaceInfo(view, Size(1920, 1080))
		wrapper.onOutputFrameAvailableForRendering(2 * SECOND_PICTURE_US, false)
		sink.render(SECOND_PICTURE_US, 0L)

		assertEquals(1, graph.drawn)
	}

	private object KeepEveryFrame : VideoFrameReleaseControl.FrameTimingEvaluator {
		override fun shouldForceReleaseFrame(
			earlyUs: Long,
			elapsedSinceLastReleaseUs: Long,
		): Boolean = false

		override fun shouldDropFrame(
			earlyUs: Long,
			elapsedRealtimeUs: Long,
			isLastFrame: Boolean,
		): Boolean = false

		override fun shouldIgnoreFrame(
			earlyUs: Long,
			positionUs: Long,
			elapsedRealtimeUs: Long,
			isLastFrame: Boolean,
			treatDroppedBuffersAsSkipped: Boolean,
		): Boolean = false
	}

	private class RecordedGraph {
		var lost = 0
			private set
		var drawn = 0
			private set
		var freed = 0
			private set
		private var output: SurfaceInfo? = null

		private val graph: VideoGraph =
			proxyOf(VideoGraph::class.java) { _, method, arguments ->
				when (method.name) {
					"setOutputSurfaceInfo" -> output = arguments[0] as? SurfaceInfo
					"renderOutputFrame" -> record(arguments[0])
				}
				if (method.returnType == Boolean::class.javaPrimitiveType) true else null
			}

		val factory: VideoGraph.Factory =
			proxyOf(VideoGraph.Factory::class.java) { _, method, _ -> if (method.name == "create") graph else false }

		private fun <T : Any> proxyOf(
			type: Class<T>,
			handler: InvocationHandler,
		): T {
			val proxy = Proxy.newProxyInstance(type.classLoader, arrayOf(type), handler)
			return requireNotNull(type.cast(proxy))
		}

		private fun record(renderTimeNs: Any?) {
			when {
				renderTimeNs == VideoFrameProcessor.DROP_OUTPUT_FRAME -> freed++
				output == null -> lost++
				else -> drawn++
			}
		}
	}

	private companion object {
		const val JOINING_MS = 5_000L
		const val SECOND_PICTURE_US = 41_708L
		val HD: Format =
			Format
				.Builder()
				.setSampleMimeType(MimeTypes.VIDEO_H265)
				.setWidth(1920)
				.setHeight(1080)
				.build()
	}
}
