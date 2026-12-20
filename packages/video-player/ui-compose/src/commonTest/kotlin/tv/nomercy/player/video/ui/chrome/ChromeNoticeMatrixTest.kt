// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.ScopeKind
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.AudioTrackPayload
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.MuteChange
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.events.VolumeChange
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.video.DisplayMessage
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

// The regression matrix for the chrome's message channel, one test per cell.
// Cell ids are the ones in player-chrome-controls/matrix.md.
//
// Every cell drives the REAL wiring: a real NMVideoPlayer emitting real events
// into a ChromeMessageChannel subscribed the way rememberChromeMessage
// subscribes it. The earlier fixes of d684cd25 (paused is not buffering) and
// 28eea986 (carried language) were first tested on a bare predicate or on one
// emit order; the cells below walk every order.
class ChromeNoticeMatrixTest {
	private val strings: TvChromeStrings = tvChromeStrings("en")

	private class Rig(
		val player: NMVideoPlayer,
		val clock: TestTimeSource,
		val channel: ChromeMessageChannel,
	)

	// A player brought to the stated phase through its real transport, then a
	// channel subscribed over it the way the composable subscribes one.
	private suspend fun rig(phase: PlayerPhase): Rig {
		val player = NMVideoPlayer(RecordingVideoBackend())
		player.setup(PlayerConfig())
		player.queue(listOf(ChromeTestItem()))
		player.load(ChromeTestItem())
		when (phase) {
			PlayerPhase.PLAYING -> player.play()
			PlayerPhase.PAUSED -> {
				player.play()
				player.pause()
			}
			else -> Unit
		}
		assertEquals(phase, player.phase(), "the rig did not reach $phase")
		val clock = TestTimeSource()
		val channel = ChromeMessageChannel(clock)
		channel.subscribeToPlayback(player, strings)
		channel.subscribeToNotices(player, strings)
		channel.mountedOver(player.phase())
		return Rig(player, clock, channel)
	}

	private fun warning(code: String): PlayerErrorEvent =
		PlayerErrorEvent(code, "", Severity.WARNING, ErrorScope(ScopeKind.CUE))

	private fun fatal(): PlayerErrorEvent = PlayerErrorEvent("decode", "", Severity.ERROR, ErrorScope(ScopeKind.CUE))

	// --- BUF: a paused player is not buffering (d684cd25) ---------------------

	@Test
	fun BUF_01_waitingWhilePausedSaysNothing() =
		runTest {
			val rig = rig(PlayerPhase.PAUSED)

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertNull(rig.channel.message, "a paused player announced a buffering wait")
		}

	@Test
	fun BUF_02_stalledWhilePausedSaysNothing() =
		runTest {
			val rig = rig(PlayerPhase.PAUSED)

			rig.player.emit(VideoEvents.Stalled, Unit)

			assertNull(rig.channel.message, "a paused player announced a stall")
		}

	@Test
	fun BUF_03_waitingWhilePlayingIsAnnounced() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertEquals(ChromeMessage(strings.buffering, ChromeMessage.Kind.Feedback), rig.channel.message)
		}

	@Test
	fun BUF_04_stalledWhilePlayingIsAnnounced() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.Stalled, Unit)

			assertEquals(ChromeMessage(strings.buffering, ChromeMessage.Kind.Feedback), rig.channel.message)
		}

	@Test
	fun BUF_05_pausingWhileTheNoticeIsUpTakesItDown() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.Waiting, Unit)

			rig.player.pause()

			assertNull(rig.channel.message, "pause left Buffering on a still frame")
		}

	@Test
	fun BUF_06_pauseThenSeekWaitStaysQuiet() =
		runTest {
			// The reported order: pause, then seek, which raises Waiting and no
			// Playing ever follows.
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.pause()

			rig.player.emit(VideoEvents.Waiting, Unit)
			rig.player.emit(VideoEvents.Waiting, Unit)

			assertNull(rig.channel.message)
		}

	@Test
	fun BUF_07_resumingAfterTheQuietWaitThenWaitingIsAnnouncedAgain() =
		runTest {
			val rig = rig(PlayerPhase.PAUSED)
			rig.player.emit(VideoEvents.Waiting, Unit)
			rig.player.play()

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertEquals(strings.buffering, rig.channel.message?.text)
		}

	@Test
	fun BUF_08_pauseDoesNotCutOffAHostNotice() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 5_000.0))

			rig.player.pause()

			assertEquals(ChromeMessage("Saved", ChromeMessage.Kind.Host), rig.channel.message)
		}

	@Test
	fun BUF_09_pauseDoesNotCutOffAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Error, fatal())

			rig.player.pause()

			assertEquals(ChromeMessage.Kind.Failure, rig.channel.message?.kind)
		}

	@Test
	fun BUF_10_pausingWhileTheStallNoticeIsUpTakesItDown() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.Stalled, Unit)
			assertEquals(strings.buffering, rig.channel.message?.text)

			rig.player.pause()

			assertNull(rig.channel.message, "pause left the stall notice on a still frame")
		}

	@Test
	fun BUF_11_pauseThenPlayThenWaitThenPauseWalksTheNoticeUpAndDownEachTime() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.pause()
			rig.player.emit(VideoEvents.Waiting, Unit)
			assertNull(rig.channel.message, "a wait while paused was announced")

			rig.player.play()
			rig.player.emit(VideoEvents.Waiting, Unit)
			assertEquals(strings.buffering, rig.channel.message?.text)

			rig.player.pause()
			assertNull(rig.channel.message, "the second pause left the notice up")
			rig.player.emit(VideoEvents.Stalled, Unit)
			assertNull(rig.channel.message, "a stall after the second pause was announced")
		}

	// --- TRK: no track notice for a carried language (28eea986) ---------------

	@Test
	fun TRK_01_subtitleRestoredWhileTheItemLoadsIsNotNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun TRK_02_audioRestoredWhileTheItemLoadsIsNotNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun TRK_03_restoreJustAfterPlayingBeginsIsNotNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 2.seconds

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun TRK_04_aPickJustInsideTheSettleWindowIsStillQuiet() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 2_999.milliseconds

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun TRK_05_aPickAfterTheSettleWindowIsNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 3.seconds + 1.milliseconds

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertEquals("${strings.language}: Nederlands", rig.channel.message?.text)
		}

	@Test
	fun TRK_06_thenextItemResetsTheSettleWindow() =
		runTest {
			// Episode one has played for a minute; episode two starts and the
			// preferences plugin restores the language again.
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 0))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 60.seconds
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun TRK_07_aChromeMountedOverAPlayingItemNamesAPickAtOnce() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

			assertEquals("${strings.subtitles}: ${strings.offValue}", rig.channel.message?.text)
		}

	@Test
	fun TRK_08_aSecondPlayingEventDoesNotRestartTheWindow() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 2.seconds
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 1.seconds + 1.milliseconds

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertEquals("${strings.language}: Nederlands", rig.channel.message?.text)
		}

	// --- NTC: an identical repeated notice restarts its timer (1d298c77) ------

	@Test
	fun NTC_01_twoIdenticalVolumeNoticesGetTwoIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Volume, VolumeChange(50))
			val first = rig.channel.noticeId
			rig.player.emit(CoreEvents.Volume, VolumeChange(50))

			assertEquals(first + 1, rig.channel.noticeId)
			assertEquals(rig.channel.message, ChromeMessage(strings.volumeMessage.replace("{level}", "50"), ChromeMessage.Kind.Host))
		}

	@Test
	fun NTC_02_twoIdenticalMuteNoticesGetTwoIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Mute, MuteChange(true))
			val first = rig.channel.noticeId
			rig.player.emit(CoreEvents.Mute, MuteChange(true))

			assertEquals(first + 1, rig.channel.noticeId)
		}

	@Test
	fun NTC_03_twoIdenticalHostNoticesGetTwoIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))
			val first = rig.channel.noticeId
			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))

			assertEquals(first + 1, rig.channel.noticeId)
		}

	@Test
	fun NTC_04_differentNoticesAlsoGetNewIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Volume, VolumeChange(50))
			val first = rig.channel.noticeId

			rig.player.emit(CoreEvents.Volume, VolumeChange(55))

			assertNotEquals(first, rig.channel.noticeId)
		}

	@Test
	fun NTC_05_aFeedbackNoticeCarriesNoExpiry() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Volume, VolumeChange(50))

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertNull(rig.channel.expiresAfterMs)
		}

	@Test
	fun NTC_06_aTimedNoticeCarriesTheVolumeWindow() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Volume, VolumeChange(50))

			assertEquals(1_200.0, rig.channel.expiresAfterMs)
		}

	@Test
	fun NTC_07_aHostNoticeWithNoDurationStaysUntilRemoved() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", null))
			assertNull(rig.channel.expiresAfterMs)
			assertEquals("Saved", rig.channel.message?.text)

			rig.player.emit(VideoEvents.RemoveMessage, Unit)
			assertNull(rig.channel.message)
		}

	// --- FAI: a playback failure is preserved (f8f75e10) ----------------------

	private fun Rig.failed(): Rig {
		player.emit(CoreEvents.Error, fatal())
		assertEquals(ChromeMessage.Kind.Failure, channel.message?.kind)
		return this
	}

	private fun Rig.stillFailed() = assertEquals(ChromeMessage(strings.error, ChromeMessage.Kind.Failure), channel.message)

	@Test
	fun FAI_01_aTimeTickDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Time, TimeUpdate(1.0, 120.0, 0.8))

			rig.stillFailed()
		}

	@Test
	fun FAI_02_aPlayingEventDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Playing, Unit)

			rig.stillFailed()
		}

	@Test
	fun FAI_03_aReadyEventDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Ready, Unit)

			rig.stillFailed()
		}

	@Test
	fun FAI_04_aPauseDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Pause, PlaySource("user"))

			rig.stillFailed()
		}

	@Test
	fun FAI_05_aWaitDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(VideoEvents.Waiting, Unit)
			rig.player.emit(VideoEvents.Stalled, Unit)

			rig.stillFailed()
		}

	@Test
	fun FAI_06_aRemoveMessageDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(VideoEvents.RemoveMessage, Unit)

			rig.stillFailed()
		}

	@Test
	fun FAI_07_aVolumeNoticeDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Volume, VolumeChange(10))
			rig.player.emit(CoreEvents.Mute, MuteChange(true))

			rig.stillFailed()
		}

	@Test
	fun FAI_08_aHostMessageDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))

			rig.stillFailed()
		}

	@Test
	fun FAI_09_aSubtitleLoadFailureNoticeDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Warning, warning("subtitle:sidecar-load-failed"))

			rig.stillFailed()
		}

	@Test
	fun FAI_10_aTrackPickDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

			rig.stillFailed()
		}

	@Test
	fun FAI_11_aFailureDoesNotExpireOnItsOwn() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))
			rig.player.emit(CoreEvents.Error, fatal())

			assertNull(rig.channel.expiresAfterMs)
			rig.channel.clear()

			rig.stillFailed()
		}

	@Test
	fun FAI_12_theNextItemReplacesTheFailureWithLoading() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			assertEquals(ChromeMessage(strings.loading, ChromeMessage.Kind.Feedback), rig.channel.message)
		}

	@Test
	fun FAI_13_aSecondErrorStillShowsAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Error, fatal())

			rig.stillFailed()
		}

	@Test
	fun FAI_14_afterTheNextItemLoadsAHostNoticeCanShowAgain() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))

			assertEquals(ChromeMessage("Saved", ChromeMessage.Kind.Host), rig.channel.message)
		}
}
