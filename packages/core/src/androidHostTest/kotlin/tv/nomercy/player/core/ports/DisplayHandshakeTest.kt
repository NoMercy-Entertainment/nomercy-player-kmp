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
import android.os.Looper
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DisplayHandshakeTest {
	private data class Request(
		val fps: Float,
		val thread: Thread,
	)

	private class RecordingTarget : FrameRateTarget {
		val requests: MutableList<Request> = CopyOnWriteArrayList()

		override fun setFrameRate(
			fps: Float,
			compatibility: Int,
			strategy: Int,
		) {
			requests += Request(fps, Thread.currentThread())
		}

		override fun setPreferredMode(modeId: Int) = Unit
	}

	private val context: Context = ApplicationProvider.getApplicationContext()
	private val target = RecordingTarget()
	private val handshake = DisplayHandshake(context, isTv = false, targetFor = { _, _ -> target }) {}
	private val frameStepUs = 41_708L
	private val frames = 12

	private fun idle() = shadowOf(Looper.getMainLooper()).idle()

	private fun attached(): DisplayHandshake {
		handshake.attach(Surface(SurfaceTexture(0)), null)
		return handshake
	}

	private fun feedFromAnotherThread(range: IntRange) {
		thread { range.forEach { handshake.onFrame(it * frameStepUs) } }.join()
	}

	@Test
	fun framesFromThePlaybackThreadAreHandledOnTheMainThread() {
		attached()
		feedFromAnotherThread(0 until frames)
		assertTrue(target.requests.isEmpty(), "nothing is decided off the main thread")

		idle()

		assertEquals(1, target.requests.size)
		assertEquals(23.976f, target.requests.single().fps, 0.01f)
		assertEquals(Looper.getMainLooper().thread, target.requests.single().thread)
	}

	@Test
	fun aFramePostedForTheLastItemNeverReachesTheNextOne() {
		attached()
		feedFromAnotherThread(0 until frames)

		handshake.newItem()
		idle()

		assertTrue(target.requests.isEmpty())
	}

	@Test
	fun aDeclaredTrackRateWinsOverFramesThatRaceWithIt() {
		attached()
		val feeders =
			List(4) { lane ->
				thread { repeat(frames) { handshake.onFrame((it * 4 + lane) * frameStepUs) } }
			}
		handshake.onTrackFrameRate(25f)
		feeders.forEach { it.join() }

		idle()

		assertEquals(25f, target.requests.first().fps)
		assertEquals(1, target.requests.size)
		assertTrue(target.requests.all { it.thread == Looper.getMainLooper().thread })
	}

	@Test
	fun reEnablingMatchingRestoresTheCurrentRateWithoutAnotherTrackEvent() {
		attached().onTrackFrameRate(24f)
		handshake.enabled = false
		handshake.onTrackFrameRate(25f)
		handshake.enabled = true
		handshake.enabled = true
		idle()
		assertEquals(listOf(24f, 0f, 25f), target.requests.map { it.fps })
	}

	@Test
	fun reEnablingOnANewItemDoesNotReuseTheLastRate() {
		attached().onTrackFrameRate(24f)
		handshake.enabled = false
		handshake.newItem()
		handshake.enabled = true
		idle()
		assertEquals(listOf(24f, 0f), target.requests.map { it.fps })
	}

	@Test
	fun clearingFromAnotherThreadFreesTheDisplayOnTheMainThread() {
		attached().onTrackFrameRate(25f)

		thread { handshake.clearSoon() }.join()
		shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))

		assertEquals(listOf(25f, 0f), target.requests.map { it.fps })
	}

	@Test
	fun stoppingFromAnotherThreadReleasesTheDisplayOnTheMainThread() {
		attached().onTrackFrameRate(25f)

		thread { handshake.stop() }.join()
		idle()

		val release: Request = target.requests.last()
		assertEquals(0f, release.fps)
		assertEquals(Looper.getMainLooper().thread, release.thread)
	}
}
