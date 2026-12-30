// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.connect

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.TransitionBackend
import tv.nomercy.player.music.TwoTrackBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SessionClockTest {
	private fun TestScope.elapse(milliseconds: Long = POSITION_REPORT_PERIOD_MS) {
		advanceTimeBy(milliseconds)
		runCurrent()
	}

	// line-start/connect-report-throttle-backwards
	@Test
	fun replayReportsTheStartAfterReportingTheEnd() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, position = 195_000))
			elapse()
			rig.player.time(0.0)
			elapse()
			assertEquals(listOf(195.0 to song.id, 0.0 to song.id), rig.channel.reported)
		}

	// sound-queue/position-old-frame-undoes-play-pause
	@Test
	fun aBroadcastFromBeforePauseCannotMoveOrResumeTheSong() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, position = 65_000))
			elapse(1_000)
			rig.player.pause()
			runCurrent()
			val pausedAt = rig.player.time()
			assertEquals(65.0, pausedAt)
			rig.receive(sessionFrame(2, position = 20_000).copy(serverTimeMs = SERVER_TIME + 900))
			assertEquals(PlayState.PAUSED, rig.player.playState())
			assertEquals(pausedAt, rig.player.time())
		}

	// sound-queue/position-reports-stop-after-seek-back
	@Test
	fun aBackwardSeekKeepsReportingOnTheSameSchedule() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, position = 160_000))
			elapse()
			elapse(2_000)
			rig.player.time(8.0)
			elapse(POSITION_REPORT_PERIOD_MS - 2_000)
			assertEquals(listOf(160.0 to song.id, 8.0 to song.id), rig.channel.reported)
			rig.player.time(13.0)
			elapse()
			assertEquals(13.0 to song.id, rig.channel.reported.last())
		}

	// sound-queue/position-sequence-not-reset-on-new-session
	@Test
	fun aNewSessionCanCountFromOneAfterTheOldSessionEnds() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(80, THERE))
			rig.receive(sessionFrame(81, THERE).copy(item = null))
			assertNull(rig.plugin.mirror.value.item)
			rig.receive(sessionFrame(1, THERE, position = 3_000).copy(item = otherSong))
			assertEquals(
				otherSong.id,
				rig.plugin.mirror.value.item
					?.id,
			)
			assertEquals(3_000L, rig.plugin.mirror.value.positionMs)
		}

	// sound-queue/seek-transfer-start-at-flag
	@Test
	fun onlyTheUserSeekAfterTransferReachesTheServer() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, THERE))
			rig.receive(sessionFrame(2, position = 37_000))
			assertEquals(37.0, rig.backend.currentTime())
			assertTrue(rig.channel.sent.isEmpty())
			rig.player.time(25.0)
			runCurrent()
			assertEquals(listOf("seek:25.0"), rig.channel.sent)
		}

	// system-setup/elapsed-compensation-bounded
	@Test
	fun theFirstOldMirrorFrameAddsAtMostOneReportInterval() {
		val frame = sessionFrame(1, THERE).copy(positionCapturedAtMs = SERVER_TIME - 90_000)
		assertEquals(frame.progressMs + POSITION_REPORT_PERIOD_MS, adjustedPositionMs(frame, SERVER_TIME))
	}

	// system-setup/empty-device-takes-frame
	@Test
	fun anEmptyDeviceShowsTheFirstSongAndPositionWithoutPlaying() =
		runTest {
			val rig = session()
			assertNull(rig.player.item())
			rig.receive(sessionFrame(1, THERE, position = 91_000))
			val mirror = rig.plugin.mirror.value
			assertEquals(song.id, mirror.item?.id)
			assertEquals(91_000L, mirror.positionMs)
			assertTrue(mirror.isPlaying)
			assertTrue(rig.backend.loadedUrls.isEmpty())
		}

	// system-setup/active-device-reports-position
	@Test
	fun activePlaybackReportsBeforeEachWatchdogDeadline() =
		runTest {
			val rig = session()
			rig.start()
			repeat(3) { index ->
				val seconds = (index + 1) * 14.0
				rig.player.time(seconds)
				elapse(14_000)
				assertEquals(seconds to song.id, rig.channel.reported.last())
			}
		}

	// system-setup/crossfade-stuck-still-reports
	@Test
	fun aStuckCrossfadeKeepsThePlayingSongAlivePastFifteenSeconds() =
		runTest {
			val opened = CompletableDeferred<String>()
			val release = CompletableDeferred<Unit>()
			val fade =
				object : TransitionBackend by TwoTrackBackend() {
					override suspend fun loadSecondary(url: String) {
						opened.complete(url)
						release.await()
					}
				}
			val rig = session(fade)
			rig.player.configureCrossfade(3.0)
			rig.start()
			backgroundScope.launch { rig.player.crossfadeTo(otherSong) }
			elapse(15_000)
			assertTrue(opened.isCompleted)
			assertEquals(otherSong.url, opened.await())
			assertTrue(rig.player.isTransitioning())
			rig.channel.reported.clear()
			elapse()
			assertTrue(rig.player.isTransitioning())
			assertEquals(listOf(0.0 to song.id), rig.channel.reported)
			release.complete(Unit)
			runCurrent()
		}

	// system-setup/report-throttle-wall-clock
	@Test
	fun aReturnTransferReportsTheLowerPositionOncePerInterval() =
		runTest {
			val rig = session()
			rig.receive(sessionFrame(1, position = 170_000))
			elapse()
			rig.receive(sessionFrame(2, THERE))
			elapse()
			rig.receive(sessionFrame(3, position = 9_000))
			rig.player.time(7.0)
			rig.player.time(4.0)
			elapse(POSITION_REPORT_PERIOD_MS - 1)
			assertEquals(listOf(170.0 to song.id), rig.channel.reported)
			elapse(1)
			assertEquals(listOf(170.0 to song.id, 4.0 to song.id), rig.channel.reported)
		}
}
