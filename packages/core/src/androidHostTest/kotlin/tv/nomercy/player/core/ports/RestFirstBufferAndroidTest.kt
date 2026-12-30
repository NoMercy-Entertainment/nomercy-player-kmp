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
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SAMPLE_RATE = 48_000
private const val BYTES_PER_SECOND = SAMPLE_RATE * 2
private const val LENGTH = 20 * BYTES_PER_SECOND

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestFirstBufferAndroidTest {
	// start/first-buffer
	@Test
	fun playbackStartsWhenTheRequestedReserveIsAvailable() {
		val context: Context = ApplicationProvider.getApplicationContext()
		val reserve = bufferConfigForDevice(context).bufferForPlaybackMs.toLong()
		val server = MockWebServer()
		val scope = CoroutineScope(Dispatchers.Main)
		val video = ExoPlayerVideoBackend(context)
		val player = video.exoPlayer
		var first: Long? = null
		player.addListener(
			object : Player.Listener {
				override fun onIsPlayingChanged(isPlaying: Boolean) {
					if (isPlaying && first == null) first = player.totalBufferedDuration
				}
			},
		)
		try {
			server.enqueue(MockResponse().setBody(recording()).throttleBody(BYTES_PER_SECOND / 4L, 100, TimeUnit.MILLISECONDS))
			val url = server.url("/recording.wav").toString()
			scope.launch {
				video.load(url, LoadOptions())
				video.play()
			}
			val started = inRealTime(shadowOf(Looper.getMainLooper())::idleFor) { first != null || player.playerError != null }
			assertTrue(started && first != null, "state=${player.playbackState}, error=${player.playerError}")
			assertTrue(requireNotNull(first) in reserve - 250..reserve + 750, "started with $first ms for $reserve ms")
		} finally {
			scope.cancel()
			video.release()
			shadowOf(Looper.getMainLooper()).idle()
			server.shutdown()
		}
	}

	private fun recording(): Buffer =
		Buffer()
			.writeUtf8("RIFF")
			.writeIntLe(LENGTH + 36)
			.writeUtf8("WAVEfmt ")
			.writeIntLe(16)
			.writeShortLe(1)
			.writeShortLe(1)
			.writeIntLe(SAMPLE_RATE)
			.writeIntLe(BYTES_PER_SECOND)
			.writeShortLe(2)
			.writeShortLe(16)
			.writeUtf8("data")
			.writeIntLe(LENGTH)
			.write(ByteArray(LENGTH))
}
