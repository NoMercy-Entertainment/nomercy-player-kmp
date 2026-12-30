// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestAudioUnderrunAndroidTest {
	@get:Rule
	val folder = TemporaryFolder()

	// sound/underrun
	@Test
	fun anEmptyAudioOutputTellsTheAppItIsWaitingForSamples() {
		val source = folder.studioWave("song.wav", studioSamples(3 * STUDIO_RATE))
		val scope = CoroutineScope(Dispatchers.Main)
		val video = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext(), scope)
		val main = shadowOf(Looper.getMainLooper())
		try {
			scope.launch {
				video.load(source, LoadOptions(autoplay = true))
			}
			assertTrue(inRealTime(main::idleFor) { video.exoPlayer.isPlaying })
			var waiting = false
			video.on(CanonicalBackendEvent.WAITING) { waiting = true }
			video.on(CanonicalBackendEvent.STALLED) { waiting = true }
			video.exoPlayer.analyticsCollector.onAudioUnderrun(16_384, 43, 120)
			main.idle()
			assertTrue(waiting, "the audio buffer emptied without a waiting or stalled event")
		} finally {
			scope.cancel()
			video.release()
			main.idle()
		}
	}
}
