// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ROUNDS = 200
private const val STEP_MILLIS = 250L
private const val PAUSE_MILLIS = 10L

/** A released engine starts nothing: no load, no playback, no second engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoAfterReleaseTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val server = MockWebServer()
	private val caller = CoroutineScope(Dispatchers.Unconfined)

	@AfterTest
	fun tearDown() {
		server.shutdown()
	}

	@Test
	fun aReleasedVideoEngineLoadsAndPlaysNothing() {
		server.enqueue(MockResponse())
		val said = mutableListOf<String>()
		repeat(3) { tryReleasedEngine(said) }
		idle()
		assertEquals(emptyList(), said)
		assertEquals(0, server.requestCount)
	}

	private fun tryReleasedEngine(said: MutableList<String>) {
		val video = ExoPlayerVideoBackend(context)
		video.on(CanonicalBackendEvent.LOAD_START) { said += "load" }
		video.on(CanonicalBackendEvent.PLAY) { said += "play" }

		video.release()
		video.release()
		caller.launch {
			video.load(address(), LoadOptions())
			video.play()
			video.prerollSource(address(), LoadOptions())
		}
	}

	@Test
	fun aReleasedAudioEngineBuildsNoSecondEngine() {
		server.enqueue(MockResponse())
		val audio = ExoPlayerAudioBackend(context, caller)

		audio.release()
		caller.launch { audio.loadSecondary(address()) }
		idle()

		assertEquals(0, server.requestCount)
	}

	private fun address(): String = server.url("/track.mp3").toString()

	// The loader threads are real and the loopers are Robolectric's, so both get time.
	private fun idle() {
		repeat(ROUNDS) {
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
			Thread.sleep(PAUSE_MILLIS)
		}
	}
}
