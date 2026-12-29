// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val LIMIT_MS: Long = 5_000L

/** A released engine answers every call without native code: a call into a destroyed mpv hangs. */
class MpvAfterReleaseTest {
	private val mpv =
		FakeLibMpv(
			builtIn =
				mapOf(
					"time-pos" to "42.0",
					"duration" to "90.0",
					"volume" to "50",
					"speed" to "1.5",
					"video-params/dw" to "1920",
					"video-params/dh" to "1080",
				),
		)

	@Test
	fun everyCallAnswersWithoutNativeCodeWithTheLastKnownValue() {
		val engine = MpvVideoBackend(mpv.library, witness = null)
		engine.release()
		val answers: MutableList<Any?> = mutableListOf()

		val caller =
			thread(isDaemon = true) {
				answers += engine.currentTime()
				answers += engine.duration()
				answers += engine.volume()
				answers += engine.playbackRate()
				answers += engine.videoSize()?.width
				answers += engine.state()
				callEverythingElse(engine)
			}
		caller.join(LIMIT_MS)

		assertEquals(emptyList<String>(), mpv.callsAfterDestroy.toList())
		assertFalse(caller.isAlive)
		assertEquals(listOf<Any?>(42.0, 90.0, 0.5f, 1.5, 1920, BackendState.IDLE), answers)
	}

	private fun callEverythingElse(engine: MpvVideoBackend) {
		engine.buffered()
		engine.bandwidthEstimate()
		engine.audioTracks()
		engine.audioTrack()
		engine.subtitleTracks()
		engine.subtitleTrack()
		engine.qualityLevels()
		engine.quality()
		engine.describeRenditions()
		engine.currentTime(1.0)
		engine.volume(1f)
		engine.mute()
		engine.unmute()
		engine.playbackRate(2.0)
		engine.setAudioFilter("")
		engine.subtitleTrack(null)
		engine.quality(null)
		engine.surfaceSize(1, 1)
		engine.pause()
		engine.stop()
		engine.videoFrameSink(NoSink)
		runBlocking {
			engine.play()
			engine.load("file.mp4", LoadOptions())
		}
		engine.release()
	}

	private object NoSink : VideoFrameSink {
		override fun format(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun display(picture: ByteBuffer): Unit = Unit
	}
}
