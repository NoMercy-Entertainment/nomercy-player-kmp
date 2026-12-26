// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.media3.common.ColorInfo
import androidx.media3.common.DebugViewProvider
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.VideoGraph
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSurface
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.lang.ref.WeakReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The decoder's surface tells the effect graph about each picture. A busy app must not delay that. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [PictureSignalThreadTest.DecoderSurface::class])
class PictureSignalThreadTest {
	private val graph: VideoGraph =
		PendingVideoOutput {}.create(
			ApplicationProvider.getApplicationContext(),
			ColorInfo.SDR_BT709_LIMITED,
			DebugViewProvider.NONE,
			object : VideoGraph.Listener {},
			Runnable::run,
			0L,
			false,
		)

	@AfterTest
	fun releaseGraph() {
		graph.release()
		DecoderSurface.pictures = null
	}

	// Media3 makes the decoder's surface first. The shaders after it need a real GPU.
	private fun makeDecoderSurface(): SurfaceTexture {
		graph.initialize()
		assertFailsWith<VideoFrameProcessingException> { graph.registerInput(0) }
		return requireNotNull(DecoderSurface.pictures)
	}

	@Test
	fun aDecodedPictureDoesNotWaitForTheMainThread() {
		val pictures = makeDecoderSurface()
		shadowOf(Looper.getMainLooper()).idle()

		signalPicture(pictures)

		assertTrue(shadowOf(Looper.getMainLooper()).isIdle, "the picture waits in the main thread's queue")
	}

	@Test
	fun aReleasedGraphLeavesNoThreadBehind() {
		makeDecoderSurface()
		assertEquals(1, effectThreads().size)

		graph.release()

		assertEquals(emptySet(), effectThreads())
	}

	// What the platform calls when the decoder queues a picture.
	private fun signalPicture(pictures: SurfaceTexture) {
		ReflectionHelpers.callStaticMethod<Unit>(
			SurfaceTexture::class.java,
			"postEventFromNative",
			ClassParameter.from(WeakReference::class.java, WeakReference(pictures)),
		)
	}

	private fun effectThreads(): Set<Thread> {
		val running = Thread.getAllStackTraces().keys
		return running.filterTo(mutableSetOf()) { it.name.startsWith("Effect:") }
	}

	@Implements(Surface::class)
	class DecoderSurface : ShadowSurface() {
		@Implementation
		override fun __constructor__(surfaceTexture: SurfaceTexture) {
			super.__constructor__(surfaceTexture)
			pictures = surfaceTexture
		}

		companion object {
			@Volatile
			var pictures: SurfaceTexture? = null
		}
	}
}
