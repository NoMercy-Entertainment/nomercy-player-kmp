// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.ScopeKind
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.AudioTrackPayload
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.ui.tv.TvChromeStrings
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

// The message channel's rules, and the strings it needs to state them.
//
// The chrome listened to two of wireFeedback's nine events, so it said nothing
// while an item loaded, nothing while a stream stalled, and nothing when a decode
// failed. Two of the three words it needed had no field at all, and the third had
// a field and no mapping — so `loading` read "Loading" in all seventy-nine locales
// that already carry the translation.
class ChromeMessageTest {
	@Test
	fun theThreeMessageWordsAreReadFromTheLocaleTable() {
		val dutch: TvChromeStrings = tvChromeStrings("nl")
		val english: TvChromeStrings = tvChromeStrings("en")

		// Each has to differ from the English, which is what proves the key is
		// being read rather than the data class default standing in.
		assertNotEquals(english.loading, dutch.loading, "loading is not read from the table")
		assertNotEquals(english.buffering, dutch.buffering, "buffering is not read from the table")
		assertNotEquals(english.error, dutch.error, "error is not read from the table")
	}

	@Test
	fun loadingAndBufferingAreDifferentSentences() {
		// One is the item arriving, the other is it running out mid-play. A
		// chrome that says the same thing for both leaves a viewer on a slow
		// connection unable to tell which is happening.
		val strings: TvChromeStrings = tvChromeStrings("en")

		assertNotEquals(strings.loading, strings.buffering)
	}

	@Test
	fun theEnglishTextIsTheWebs() {
		val strings: TvChromeStrings = tvChromeStrings("en")

		assertEquals("Loading…", strings.loading)
		assertEquals("Buffering…", strings.buffering)
		assertTrue(strings.error.startsWith("Something went wrong"), "error was ${strings.error}")
	}

	@Test
	fun theEndOfAPluginMessageTakesDownThatMessageOnly() {
		val channel = ChromeMessageChannel()

		channel.fromPlugin("Skipping intro")
		assertEquals("Skipping intro", channel.message?.text)
		channel.fromPlugin(null)
		assertEquals(null, channel.message)

		channel.fromPlugin("Skipping intro")
		channel.timed("Volume 50%")
		channel.fromPlugin(null)
		assertEquals("Volume 50%", channel.message?.text)
	}

	// The distinction the web keeps as `messageIsFeedback`. `playing` and `time`
	// end a buffering notice because those events mean the buffering ended; they
	// must not cut off a sentence the host asked for.
	// Reported on a phone: "if I pause and then seek I get to the fake
	// buffering state". A seek raises Waiting, and Playing — the only thing
	// that cleared the notice — never comes, because a paused player is not
	// going to start.
	@Test
	fun aPausedPlayerIsNotBuffering() {
		assertEquals(false, waitIsWorthAnnouncing(PlayerPhase.PAUSED))
	}

	// The notice still has to appear for every wait that IS one. Named rather
	// than counted: a predicate that answered false everywhere would satisfy
	// the test above on its own.
	@Test
	fun everyOtherPhaseStillAnnouncesTheWait() {
		val silent: List<PlayerPhase> = PlayerPhase.entries.filterNot { waitIsWorthAnnouncing(it) }

		assertEquals(listOf(PlayerPhase.PAUSED), silent)
	}

	// Reported on a television: "English (Full)" was chosen, the notice said so,
	// and no subtitle ever appeared. The subtitle file had failed to load and
	// nothing said so; the viewer saw the choice confirmed and then a blank
	// picture.
	private fun warning(code: String): PlayerErrorEvent =
		PlayerErrorEvent(
			code = code,
			message = "",
			severity = Severity.WARNING,
			scope = ErrorScope(ScopeKind.CUE),
		)

	@Test
	fun aSubtitleThatFailedToLoadIsSaidOnScreen() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val strings: TvChromeStrings = tvChromeStrings("en")
		val channel = ChromeMessageChannel(locale = "nl")
		channel.subscribeToNotices(player, strings)

		val failure = warning("subtitle:sidecar-load-failed").copy(context = mapOf("httpStatus" to 404))
		player.emit(CoreEvents.Warning, failure)

		assertEquals("Dit bestand staat nu niet op de server.", channel.message?.text)
	}

	@Test
	fun anUnrelatedWarningStaysOffTheScreen() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val channel = ChromeMessageChannel()
		channel.subscribeToNotices(player, tvChromeStrings("en"))

		player.emit(CoreEvents.Warning, warning("subtitle:font-missing"))

		assertEquals(null, channel.message)
	}

	// Reported on a television: every next episode put "Subtitles: English
	// (Full)" on the picture. Nobody picked anything; the preferences plugin
	// carried the viewer's language into the new item, and the notice for a
	// pick read that as one. A notice there tells the viewer nothing.
	private fun episodeStart(player: NMVideoPlayer) {
		player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
		player.emit(CoreEvents.Playing, Unit)
	}

	@Test
	fun theLanguageCarriedIntoTheNextEpisodeIsNotAnnounced() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val clock = TestTimeSource()
		val channel = ChromeMessageChannel(clock)
		channel.subscribeToNotices(player, tvChromeStrings("en"))

		// The restore lands while the item loads, or just after it starts.
		player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
		player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))
		player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 0.0))
		player.emit(CoreEvents.Playing, Unit)
		clock += 1.seconds
		player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 0.0))

		assertEquals(null, channel.message)
	}

	@Test
	fun aTrackTheViewerPicksWhilePlayingIsStillNamed() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val clock = TestTimeSource()
		val channel = ChromeMessageChannel(clock)
		val strings: TvChromeStrings = tvChromeStrings("en")
		channel.subscribeToNotices(player, strings)
		episodeStart(player)

		clock += 10.seconds
		player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

		assertEquals("${strings.subtitles}: ${strings.offValue}", channel.message?.text)
	}

	// A chrome mounted over a running item gets no Playing; a pick there is
	// still a pick.
	@Test
	fun aChromeMountedOverARunningItemNamesTheNextPick() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val channel = ChromeMessageChannel(TestTimeSource())
		val strings: TvChromeStrings = tvChromeStrings("en")
		channel.subscribeToNotices(player, strings)
		channel.mountedOver(PlayerPhase.PAUSED)

		player.emit(CoreEvents.Subtitle, SubtitlePayload(track = null))

		assertEquals("${strings.subtitles}: ${strings.offValue}", channel.message?.text)
	}

	// Reported on a television: cycling the audio language showed no message.
	// The engine buffers on every audio switch, and "Buffering" took its place.
	@Test
	fun theBufferingOfAnAudioSwitchDoesNotReplaceItsNotice() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val channel = ChromeMessageChannel(TestTimeSource())
		val strings: TvChromeStrings = tvChromeStrings("en")
		channel.subscribeToPlayback(player, strings)
		channel.subscribeToNotices(player, strings)
		channel.mountedOver(PlayerPhase.PLAYING)

		player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = null))
		player.emit(VideoEvents.Waiting, Unit)

		assertEquals("${strings.language}: ${strings.offValue}", channel.message?.text)
	}

	@Test
	fun aWaitThatOutlastsTheNoticeIsStillAnnounced() {
		val channel = ChromeMessageChannel()
		channel.timed("Language: Japanese")
		channel.feedback("Buffering…")

		channel.clear()

		assertEquals(ChromeMessage("Buffering…", ChromeMessage.Kind.Feedback), channel.message)
	}

	@Test
	fun aWaitThatEndedUnderTheNoticeLeavesNothingBehind() {
		val channel = ChromeMessageChannel()
		channel.timed("Language: Japanese")
		channel.feedback("Buffering…")

		channel.clearFeedback()
		channel.clear()

		assertEquals(null, channel.message)
	}

	@Test
	fun aHostMessageAndAFeedbackMessageAreNotTheSameKind() {
		val buffering = ChromeMessage("Buffering…", ChromeMessage.Kind.Feedback)
		val asked = ChromeMessage("Saved to your list", ChromeMessage.Kind.Host)

		assertNotEquals(buffering.kind, asked.kind)
	}

	@Test
	fun aTimedNoticeCannotEraseAPlaybackFailure() {
		val channel = ChromeMessageChannel()
		channel.failure("Decoder failed")

		channel.timed("Volume 50")
		channel.clear()

		assertEquals(ChromeMessage("Decoder failed", ChromeMessage.Kind.Failure), channel.message)
	}

	@Test
	fun aHostNoticeCannotEraseAPlaybackFailure() {
		val channel = ChromeMessageChannel()
		channel.failure("Decoder failed")

		channel.host("Saved", 1_200.0)
		channel.clear()

		assertEquals(ChromeMessage("Decoder failed", ChromeMessage.Kind.Failure), channel.message)
	}

	@Test
	fun aPlaybackFailureStaysUntilTheNextItemLoads() {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val strings = tvChromeStrings("en")
		val channel = ChromeMessageChannel()
		channel.subscribeToPlayback(player, strings)
		channel.failure("Decoder failed")

		channel.feedback(strings.buffering)
		assertEquals(ChromeMessage("Decoder failed", ChromeMessage.Kind.Failure), channel.message)

		player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))
		assertEquals(ChromeMessage(strings.loading, ChromeMessage.Kind.Feedback), channel.message)
	}

	@Test
	fun identicalTimedNoticesHaveDifferentIds() {
		val channel = ChromeMessageChannel()
		channel.timed("Volume 50")
		val firstId = channel.noticeId

		channel.timed("Volume 50")

		assertEquals(firstId + 1, channel.noticeId)
	}
}
