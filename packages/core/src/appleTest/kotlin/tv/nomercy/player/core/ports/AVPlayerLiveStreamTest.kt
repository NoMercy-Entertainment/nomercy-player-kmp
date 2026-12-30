// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVFoundationErrorDomain
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.dateByAddingTimeInterval
import platform.Foundation.runUntilDate
import tv.nomercy.player.core.device.AppleError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal const val SERVER = "http://127.0.0.1:8787"
private const val TURN_SECONDS = 0.25
private val PATIENCE = 40.seconds
private val SETTLE = 8.seconds

/**
 * AVPlayer against the playlists in `src/appleTest/streams`; the simulator test task serves them.
 *
 * `open.m3u8` never ends, `ending.m3u8` gets its end tag some seconds after its first request,
 * `vod.m3u8` is a film.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class AVPlayerLiveStreamTest {
	@Test
	fun aReadyItemWithNoEndHasAnOpenDuration() {
		assertTrue(isOpenDuration(Double.POSITIVE_INFINITY))
		assertTrue(isOpenDuration(Double.NaN))
		assertFalse(isOpenDuration(60.0))
	}

	@Test
	fun anOpenPlaylistIsLive() =
		playing("open.m3u8") { engine, _ ->
			assertTrue(within(PATIENCE) { engine.isLive() }, "a window without an end is live")
		}

	@Test
	fun aStreamThatEndsIsNotLiveAnyMore() =
		playing("ending.m3u8") { engine, said ->
			assertTrue(within(PATIENCE) { engine.isLive() }, "live before its end")
			assertTrue(within(PATIENCE) { !engine.isLive() }, "not live after its end")
			assertEquals(listOf(true, false), said)
		}

	@Test
	fun aFilmIsNeverLive() =
		playing("vod.m3u8") { engine, said ->
			assertTrue(within(PATIENCE) { engine.duration() > 0.0 }, "the film never opened")
			within(SETTLE) { engine.isLive() }
			assertEquals(emptyList(), said)
		}

	// live/window-replaced
	@Test
	fun aDecodeErrorAfterTheWholeWindowExpiresPlaysTheReplacementLive() =
		broadcast { engine, window ->
			var played = 0
			engine.on(CanonicalBackendEvent.PLAY) { played += 1 }
			window.replace()
			assertTrue(engine.restartAfterDecodeError(decodeError()))
			assertTrue(within(PATIENCE) { window.fetchedNewMedia() && engine.state() == BackendState.PLAYING })
			val resumed = engine.currentTime()
			val advancing =
				within(SETTLE) {
					val current = engine.currentTime()
					current > resumed && engine.seekableRanges().any { current in it }
				}
			assertTrue(advancing)
			assertTrue(engine.isLive())
			assertEquals(1, played)
		}

	// live/retain-init
	@Test
	fun playbackCrossesTheOriginalEndWhenTheRefreshOmitsTheUnchangedMap() =
		broadcast { engine, window ->
			val originalEnd = engine.seekableRanges().last().end
			window.extendWithoutMap()
			assertTrue(within(PATIENCE) { window.fetchedNewMedia() && engine.currentTime() > originalEnd })
			assertTrue(engine.isLive())
		}

	private fun broadcast(check: (AVPlayerVideoBackend, BroadcastWindow) -> Unit) {
		val window = BroadcastWindow()
		withQualityServer(QualityLine.FAST, window) { url ->
			playing(url) { engine, _ ->
				assertTrue(within(PATIENCE) { engine.isLive() && engine.currentTime() > 0.0 })
				assertTrue(within(SETTLE) { engine.seekableRanges().isNotEmpty() })
				check(engine, window)
			}
		}
	}

	@Test
	fun aDecodeErrorOnAFilmStands() =
		playing("vod.m3u8") { engine, _ ->
			assertTrue(within(PATIENCE) { engine.duration() > 0.0 }, "the film never opened")

			assertFalse(engine.restartAfterDecodeError(decodeError()))
		}

	private fun decodeError(): AppleError = AppleError(AVFoundationErrorDomain, AVErrorDecodeFailed, 0)

	private fun playing(
		playlist: String,
		body: (AVPlayerVideoBackend, List<Boolean>) -> Unit,
	) {
		val url = if (playlist.startsWith("http://")) playlist else "$SERVER/$playlist"
		val probe = NSURL(string = "$SERVER/vod.m3u8")
		assertTrue(within(SETTLE) { NSData.dataWithContentsOfURL(probe) != null }, "nothing serves $url")
		AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null)
		AVAudioSession.sharedInstance().setActive(true, null)

		val engine = AVPlayerVideoBackend()
		val said: MutableList<Boolean> = mutableListOf()
		engine.on(CanonicalBackendEvent.LIVE) { said += engine.isLive() }
		try {
			runBlocking {
				engine.load(url, LoadOptions())
				engine.play()
			}
			body(engine, said)
		} finally {
			engine.release()
		}
	}

	private fun within(
		patience: kotlin.time.Duration,
		done: () -> Boolean,
	): Boolean {
		val started = TimeSource.Monotonic.markNow()
		while (started.elapsedNow() < patience) {
			if (done()) return true
			NSRunLoop.currentRunLoop.runUntilDate(NSDate().dateByAddingTimeInterval(TURN_SECONDS))
		}

		return false
	}
}
