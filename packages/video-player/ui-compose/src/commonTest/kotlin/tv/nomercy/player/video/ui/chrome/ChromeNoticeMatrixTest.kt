// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.ReasonCode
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

// One test per event order of the chrome's message channel, on the real wiring:
// a real NMVideoPlayer emits into a channel subscribed as rememberChromeMessage does.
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
	fun buffering01_waitingWhilePausedSaysNothing() =
		runTest {
			val rig = rig(PlayerPhase.PAUSED)

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertNull(rig.channel.message, "a paused player announced a buffering wait")
		}

	@Test
	fun buffering02_stalledWhilePausedSaysNothing() =
		runTest {
			val rig = rig(PlayerPhase.PAUSED)

			rig.player.emit(VideoEvents.Stalled, Unit)

			assertNull(rig.channel.message, "a paused player announced a stall")
		}

	@Test
	fun buffering03_waitingWhilePlayingIsAnnounced() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertEquals(ChromeMessage(strings.buffering, ChromeMessage.Kind.Feedback), rig.channel.message)
		}

	@Test
	fun buffering04_stalledWhilePlayingIsAnnounced() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.Stalled, Unit)

			assertEquals(ChromeMessage(strings.buffering, ChromeMessage.Kind.Feedback), rig.channel.message)
		}

	@Test
	fun buffering05_pausingWhileTheNoticeIsUpTakesItDown() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.Waiting, Unit)

			rig.player.pause()

			assertNull(rig.channel.message, "pause left Buffering on a still frame")
		}

	@Test
	fun buffering06_pauseThenSeekWaitStaysQuiet() =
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
	fun buffering07_resumingAfterTheQuietWaitThenWaitingIsAnnouncedAgain() =
		runTest {
			val rig = rig(PlayerPhase.PAUSED)
			rig.player.emit(VideoEvents.Waiting, Unit)
			rig.player.play()

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertEquals(strings.buffering, rig.channel.message?.text)
		}

	@Test
	fun buffering08_pauseDoesNotCutOffAHostNotice() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 5_000.0))

			rig.player.pause()

			assertEquals(ChromeMessage("Saved", ChromeMessage.Kind.Host), rig.channel.message)
		}

	@Test
	fun buffering09_pauseDoesNotCutOffAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Error, fatal())

			rig.player.pause()

			assertEquals(ChromeMessage.Kind.Failure, rig.channel.message?.kind)
		}

	@Test
	fun buffering10_pausingWhileTheStallNoticeIsUpTakesItDown() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.Stalled, Unit)
			assertEquals(strings.buffering, rig.channel.message?.text)

			rig.player.pause()

			assertNull(rig.channel.message, "pause left the stall notice on a still frame")
		}

	@Test
	fun buffering11_pauseThenPlayThenWaitThenPauseWalksTheNoticeUpAndDownEachTime() =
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
	fun track01_subtitleRestoredWhileTheItemLoadsIsNotNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun track02_audioRestoredWhileTheItemLoadsIsNotNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun track03_restoreJustAfterPlayingBeginsIsNotNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 2.seconds

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun track04_aPickJustInsideTheSettleWindowIsStillQuiet() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 2_999.milliseconds

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

			assertNull(rig.channel.message?.takeIf { it.kind == ChromeMessage.Kind.Host })
		}

	@Test
	fun track05_aPickAfterTheSettleWindowIsNamed() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
			rig.player.emit(CoreEvents.Playing, Unit)
			rig.clock += 3.seconds + 1.milliseconds

			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))

			assertEquals("${strings.language}: Nederlands", rig.channel.message?.text)
		}

	@Test
	fun track06_thenextItemResetsTheSettleWindow() =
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
	fun track07_aChromeMountedOverAPlayingItemNamesAPickAtOnce() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

			assertEquals("${strings.subtitles}: ${strings.offValue}", rig.channel.message?.text)
		}

	@Test
	fun track08_aSecondPlayingEventDoesNotRestartTheWindow() =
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
	fun notice01_twoIdenticalVolumeNoticesGetTwoIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Volume, VolumeChange(50))
			val first = rig.channel.noticeId
			rig.player.emit(CoreEvents.Volume, VolumeChange(50))

			assertEquals(first + 1, rig.channel.noticeId)
			assertEquals(
				rig.channel.message,
				ChromeMessage(strings.volumeMessage.replace("{level}", "50"), ChromeMessage.Kind.Host),
			)
		}

	@Test
	fun notice02_twoIdenticalMuteNoticesGetTwoIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Mute, MuteChange(true))
			val first = rig.channel.noticeId
			rig.player.emit(CoreEvents.Mute, MuteChange(true))

			assertEquals(first + 1, rig.channel.noticeId)
		}

	@Test
	fun notice03_twoIdenticalHostNoticesGetTwoIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))
			val first = rig.channel.noticeId
			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))

			assertEquals(first + 1, rig.channel.noticeId)
		}

	@Test
	fun notice04_differentNoticesAlsoGetNewIds() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Volume, VolumeChange(50))
			val first = rig.channel.noticeId

			rig.player.emit(CoreEvents.Volume, VolumeChange(55))

			assertNotEquals(first, rig.channel.noticeId)
		}

	@Test
	fun notice05_aWaitLeavesTheWindowOfANoticeAlone() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(CoreEvents.Volume, VolumeChange(50))
			val notice = rig.channel.message

			rig.player.emit(VideoEvents.Waiting, Unit)

			assertEquals(notice, rig.channel.message)
			assertEquals(1_200.0, rig.channel.expiresAfterMs)
		}

	@Test
	fun notice06_aTimedNoticeCarriesTheVolumeWindow() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)

			rig.player.emit(CoreEvents.Volume, VolumeChange(50))

			assertEquals(1_200.0, rig.channel.expiresAfterMs)
		}

	@Test
	fun notice07_aHostNoticeWithNoDurationStaysUntilRemoved() =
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

	private fun Rig.stillFailed() =
		assertEquals(ChromeMessage(player.errorText(fatal()), ChromeMessage.Kind.Failure), channel.message)

	@Test
	fun failure01_aTimeTickDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Time, TimeUpdate(1.0, 120.0, 0.8))

			rig.stillFailed()
		}

	@Test
	fun failure02_aPlayingEventDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Playing, Unit)

			rig.stillFailed()
		}

	@Test
	fun failure03_aReadyEventDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Ready, Unit)

			rig.stillFailed()
		}

	@Test
	fun failure04_aPauseDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Pause, PlaySource("user"))

			rig.stillFailed()
		}

	@Test
	fun failure05_aWaitDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(VideoEvents.Waiting, Unit)
			rig.player.emit(VideoEvents.Stalled, Unit)

			rig.stillFailed()
		}

	@Test
	fun failure06_aRemoveMessageDoesNotWipeAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(VideoEvents.RemoveMessage, Unit)

			rig.stillFailed()
		}

	@Test
	fun failure07_aVolumeNoticeDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Volume, VolumeChange(10))
			rig.player.emit(CoreEvents.Mute, MuteChange(true))

			rig.stillFailed()
		}

	@Test
	fun failure08_aHostMessageDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))

			rig.stillFailed()
		}

	@Test
	fun failure09_aSubtitleLoadFailureNoticeDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Warning, warning("subtitle:sidecar-load-failed"))

			rig.stillFailed()
		}

	@Test
	fun failure10_aTrackPickDoesNotReplaceAFailure() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

			rig.stillFailed()
		}

	@Test
	fun failure11_aFailureDoesNotExpireOnItsOwn() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING)
			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))
			rig.player.emit(CoreEvents.Error, fatal())

			assertNull(rig.channel.expiresAfterMs)
			rig.channel.clear()

			rig.stillFailed()
		}

	@Test
	fun failure12_theNextItemReplacesTheFailureWithLoading() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()

			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			assertEquals(ChromeMessage(strings.loading, ChromeMessage.Kind.Feedback), rig.channel.message)
		}

	// errors/latest
	@Test
	fun aSecondFailureReplacesTheFirstExplanation() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()
			val first = rig.channel.message
			val second = fatal().copy(reason = ReasonCode.SOURCE_CORRUPT)

			rig.player.emit(CoreEvents.Error, second)

			assertNotEquals(first, rig.channel.message)
			assertEquals(ChromeMessage(rig.player.errorText(second), ChromeMessage.Kind.Failure), rig.channel.message)
		}

	@Test
	fun failure14_afterTheNextItemLoadsAHostNoticeCanShowAgain() =
		runTest {
			val rig = rig(PlayerPhase.PLAYING).failed()
			rig.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

			rig.player.emit(VideoEvents.DisplayMessage, DisplayMessage("Saved", 1_000.0))

			assertEquals(ChromeMessage("Saved", ChromeMessage.Kind.Host), rig.channel.message)
		}
}
