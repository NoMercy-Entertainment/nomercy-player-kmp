// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import android.media.AudioFocusRequest as FocusRequest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [AndroidAudioFocusPortTest.SlowAudioManager::class])
class AndroidAudioFocusPortTest {
	private val port = AndroidAudioFocusPort(ApplicationProvider.getApplicationContext<Context>())

	@Before
	fun setUp() {
		asked.set(0)
		firstAsked = CountDownLatch(1)
		secondAsked = CountDownLatch(1)
	}

	// Android takes the focus away from the first request when a second one of the same app comes in.
	@Test
	fun twoPlaysAtTheSameMomentAskForTheFocusOnce() {
		val threads = Executors.newFixedThreadPool(2)
		try {
			val first = threads.submit(Callable { port.request {} })
			firstAsked.await(ANSWER_SECONDS, TimeUnit.SECONDS)
			val second = threads.submit(Callable { port.request {} })
			val answers = listOf(first, second).map { it.get(ANSWER_SECONDS, TimeUnit.SECONDS) }

			assertEquals(List(2) { FocusRequestResult.GRANTED }, answers)
			assertEquals(1, asked.get())
		} finally {
			threads.shutdownNow()
		}
	}

	@Test
	fun aPlayAfterTheFocusWasGivenBackAsksAgain() {
		secondAsked.countDown()
		port.request {}
		port.abandon()
		port.request {}

		assertEquals(2, asked.get())
	}

	/** Keeps the first request open until a second one comes in, or until it is clear that none does. */
	@Implements(AudioManager::class)
	class SlowAudioManager : ShadowAudioManager() {
		@Implementation
		override fun requestAudioFocus(audioFocusRequest: FocusRequest): Int {
			if (asked.incrementAndGet() > 1) secondAsked.countDown()
			firstAsked.countDown()
			secondAsked.await(OVERLAP_MS, TimeUnit.MILLISECONDS)
			return super.requestAudioFocus(audioFocusRequest)
		}
	}

	private companion object {
		const val ANSWER_SECONDS = 5L
		const val OVERLAP_MS = 500L
		val asked = AtomicInteger()

		@Volatile
		var firstAsked = CountDownLatch(1)

		@Volatile
		var secondAsked = CountDownLatch(1)
	}
}
