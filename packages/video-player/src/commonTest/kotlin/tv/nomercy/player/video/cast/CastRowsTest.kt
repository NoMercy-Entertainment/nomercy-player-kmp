// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.CastSenderEventKeys
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.SegmentBoundary
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.VideoItem
import tv.nomercy.player.video.cast.receiver.ReceiverCommand
import tv.nomercy.player.video.cast.receiver.ReceiverStateEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A whole player casting: the phone's queue and clock against the television's. */
class CastRowsTest {
	private class Cast(
		val player: NMVideoPlayer,
		val plugin: CastSenderPlugin,
		val room: Room,
	) {
		fun loaded(): List<String> = room.cast.loads.map { it.contentId.substringAfterLast('/') }
	}

	private suspend fun TestScope.casting(
		items: List<VideoItem> = listOf(VideoItem("a"), VideoItem("b"), VideoItem("c")),
		at: Double = 0.0,
		config: CastConfig = CastConfig(),
		local: FakeVideoBackend = FakeVideoBackend(),
	): Cast {
		val player = NMVideoPlayer(local, local, scope = backgroundScope)
		player.setup()
		player.queue(items)
		player.play()
		if (at > 0.0) player.time(at)
		runCurrent()

		val room = Room(this, config = config)
		val eager = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
		val plugin = CastSenderPlugin(player, eager, room.sender)
		player.addPlugin(plugin)
		runCurrent()
		room.cast.join()
		runCurrent()
		return Cast(player, plugin, room)
	}

	private fun TestScope.televisionEnds(cast: Cast) {
		cast.room.cast.tv
			.finished()
		runCurrent()
	}

	// cast-behavior 13
	@Test
	fun aCastBeforeAnythingWasWatchedStartsAtTheBeginning() =
		runTest {
			val cast = casting()

			assertEquals(listOf("a.m3u8"), cast.loaded())
			assertEquals(
				0.0,
				cast.room.cast.loads
					.single()
					.positionSeconds,
			)
		}

	// cast-behavior 13
	@Test
	fun aCastAtTheEndOfTheFilmAsksForThatPlace() =
		runTest {
			val cast = casting(at = END_SECONDS)

			assertEquals(
				END_SECONDS,
				cast.room.cast.loads
					.single()
					.positionSeconds,
			)
		}

	// cast-behavior 35
	@Test
	fun aLoadCarriesTheFilmsPlaceHoweverLongThePhoneWasOn() =
		runTest {
			advanceTimeBy(ONE_DAY_MS)

			val cast = casting(at = 30.0)

			assertEquals(
				30.0,
				cast.room.cast.loads
					.single()
					.positionSeconds,
			)
		}

	// cast-behavior 18
	@Test
	fun volumeGoesAsAbsoluteLevelsSoALostStepDoesNotAddUp() =
		runTest {
			val cast = casting()

			cast.plugin.setVolume(20)
			cast.plugin.setVolume(80)
			cast.plugin.setVolume(40)

			assertEquals(
				listOf(0.2, 0.8, 0.4),
				cast.room.cast.controls
					.filterIsInstance<GoogleCastControl.Volume>()
					.map { it.level },
			)
		}

	// cast-behavior 20, cast-behavior 37
	@Test
	fun theNextItemComesFromTheQueueAsItIsNow() =
		runTest {
			val cast = casting()
			cast.player.queueMove(2, 1)

			televisionEnds(cast)

			assertEquals(listOf("a.m3u8", "c.m3u8"), cast.loaded())
		}

	// cast-behavior 20
	@Test
	fun anItemAddedInFrontOfTheOneThatPlaysDoesNotRestartTheTelevision() =
		runTest {
			val cast = casting()

			cast.player.queuePrepend(VideoItem("z"))
			runCurrent()

			assertEquals(listOf("a.m3u8"), cast.loaded())
		}

	// cast-behavior 20
	@Test
	fun removingTheItemThatPlaysOpensTheNextOneOnTheTelevision() =
		runTest {
			val cast = casting()

			cast.player.queueRemove("a")
			runCurrent()

			assertEquals("b", cast.player.item()?.id)
			assertEquals(listOf("a.m3u8", "b.m3u8"), cast.loaded())
			assertTrue(
				cast.room.cast.controls
					.none { it == GoogleCastControl.Stop },
			)
		}

	// cast-behavior 20, cast-behavior 37
	@Test
	fun anEmptiedQueueEndsQuietly() =
		runTest {
			val cast = casting()
			cast.player.queueClear()

			televisionEnds(cast)

			assertEquals(listOf("a.m3u8"), cast.loaded())
			assertTrue(cast.room.failures().isEmpty())
		}

	// cast-behavior 20
	@Test
	fun aQueueOfTwoThousandItemsSendsOneAtATime() =
		runTest {
			val cast = casting(items = (1..LONG_QUEUE).map { VideoItem("$it") })

			televisionEnds(cast)

			assertEquals(listOf("1.m3u8", "2.m3u8"), cast.loaded())
		}

	// cast-behavior 21
	@Test
	fun theTelevisionsPlaceClosesTheSkipRegionAndASkipSeeksTheTelevision() =
		runTest {
			val cast = casting()
			val closed: MutableList<SegmentBoundary> = mutableListOf()
			cast.player.on(VideoEvents.SegmentBoundary) { closed += it }
			val intro = SegmentBoundary(id = "intro", kind = "intro", startTime = 0.0, endTime = INTRO_END)
			cast.player.playSegment(intro)
			runCurrent()

			cast.room.receiver.broadcast(state(positionMs = (INTRO_END * 1000).toLong()))
			runCurrent()
			cast.player.time(SKIP_TO)
			runCurrent()

			assertEquals(listOf(intro), closed)
			assertEquals(
				ReceiverCommand.Seek((SKIP_TO * 1000).toLong()),
				cast.room.playback.commands
					.last(),
			)
		}

	// cast-behavior 26
	@Test
	fun aTelevisionThatStartedAgainIsLoadedFromWhereItWas() =
		runTest {
			val cast = casting()
			cast.room.receiver.broadcast(state(positionMs = 42_000))
			runCurrent()

			cast.room.cast.senderEvents
				?.onSessionEnded("cast-session-lost-2005")
			runCurrent()
			cast.room.cast.join()
			runCurrent()

			assertEquals(listOf("a.m3u8", "a.m3u8"), cast.loaded())
			assertEquals(
				42.0,
				cast.room.cast.loads
					.last()
					.positionSeconds,
				CLOCK_SLACK_SECONDS,
			)
		}

	// cast-behavior 31
	@Test
	fun signInDataThatRunsOutAtASeekIsAnsweredAndTheSeekStands() =
		runTest {
			var asked = 0
			val cast = casting(config = CastConfig(credentials = { CastCredentials("data-${++asked}") }))

			cast.room.receiver.requestCredentials()
			cast.player.time(SKIP_TO)
			runCurrent()

			assertTrue(
				cast.room.cast.senderSent
					.last()
					.second
					.contains("data-$asked"),
			)
			assertEquals(
				ReceiverCommand.Seek((SKIP_TO * 1000).toLong()),
				cast.room.playback.commands
					.last(),
			)
		}

	// cast-behavior 32
	@Test
	fun aMessageFromANewerAppWithMoreFieldsIsStillRead() =
		runTest {
			var asked = 0
			val cast = casting(config = CastConfig(credentials = { CastCredentials("data-${++asked}") }))
			val before: Int = asked

			cast.room.cast.tv
				.send(null, """{"type":"some-later-thing","more":1}""")
			cast.room.cast.tv
				.send(null, """{"type":"credentials","more":1}""")
			runCurrent()

			assertEquals(before + 1, asked)
		}

	// cast-behavior 27
	@Test
	fun aTitleOpenedOnTheTelevisionIsToldToTheSenderOnce() =
		runTest {
			val cast = casting()
			val told: MutableList<String> = mutableListOf()
			cast.player.on(CastSenderEventKeys.MediaChangedOnPlayer) { told += it.contentId }
			val own: String =
				cast.room.cast.loads
					.single()
					.contentId

			cast.room.cast.senderEvents
				?.onMediaChanged(own)
			cast.room.cast.senderEvents
				?.onMediaChanged(OTHER_TITLE)
			cast.room.cast.senderEvents
				?.onMediaChanged(OTHER_TITLE)
			runCurrent()

			assertEquals(listOf(OTHER_TITLE), told)
		}

	private fun twoLanguages(): FakeVideoBackend =
		FakeVideoBackend().apply {
			subtitleTracks = listOf(SubtitleTrack("s0", "en", "English"), SubtitleTrack("s1", "nl", "Dutch"))
			audio = listOf(AudioTrack("a0", "en", "English"), AudioTrack("a1", "nl", "Dutch"))
		}

	private fun TestScope.televisionSays(
		cast: Cast,
		active: List<Long> = listOf(AUDIO_EN),
		rate: Double = 1.0,
	) {
		val tracks =
			listOf(
				CastTrack(TEXT_EN, CastTrackType.TEXT, "en-US", "English"),
				CastTrack(TEXT_NL, CastTrackType.TEXT, "nl", "Dutch"),
				CastTrack(AUDIO_EN, CastTrackType.AUDIO, "en", "English"),
				CastTrack(AUDIO_NL, CastTrackType.AUDIO, "nl", "Dutch"),
			)
		cast.room.cast.senderEvents?.onSettings(
			CastReceiverSettings(playbackRate = rate, tracks = tracks, activeTrackIds = active),
		)
		runCurrent()
	}

	private fun refusals(cast: Cast): MutableList<String?> {
		val reasons: MutableList<String?> = mutableListOf()
		cast.player.on(CastSenderEventKeys.FailedOnPlayer) { reasons += it.reason }
		return reasons
	}

	private inline fun <reified T : GoogleCastControl> Cast.sent(): List<T> = room.cast.controls.filterIsInstance<T>()

	// cast-behavior 19
	@Test
	fun aSubtitlePickedWhileCastingPlaysOnTheTelevision() =
		runTest {
			val cast = casting(local = twoLanguages())
			televisionSays(cast)

			cast.player.subtitle(cast.player.subtitles()[1])
			runCurrent()

			assertEquals(listOf(TEXT_NL, AUDIO_EN), cast.sent<GoogleCastControl.ActiveTracks>().last().trackIds)
		}

	// cast-behavior 19
	@Test
	fun anAudioTrackAndASpeedPickedWhileCastingGoToTheTelevision() =
		runTest {
			val cast = casting(local = twoLanguages())
			televisionSays(cast)

			cast.player.audioTrack(cast.player.audioTracks()[1])
			cast.player.playbackRate(FASTER)
			runCurrent()

			assertEquals(listOf(AUDIO_NL), cast.sent<GoogleCastControl.ActiveTracks>().last().trackIds)
			assertEquals(FASTER, cast.sent<GoogleCastControl.PlaybackRate>().single().rate)
		}

	// cast-behavior 19
	@Test
	fun aPickMadeBeforeTheCastGoesWithIt() =
		runTest {
			val cast = casting(local = twoLanguages())
			cast.player.playbackRate(FASTER)

			televisionSays(cast)

			assertEquals(FASTER, cast.sent<GoogleCastControl.PlaybackRate>().single().rate)
		}

	// cast-behavior 19
	@Test
	fun aPickOnTheTelevisionShowsAtTheSenderAndIsNotSentBack() =
		runTest {
			val cast = casting(local = twoLanguages())
			televisionSays(cast)

			televisionSays(cast, active = listOf(TEXT_NL, AUDIO_NL), rate = FASTER)

			assertEquals("nl", cast.player.subtitle()?.language)
			assertEquals("nl", cast.player.audioTrack()?.language)
			assertEquals(FASTER, cast.player.playbackRate())
			assertTrue(cast.sent<GoogleCastControl.ActiveTracks>().isEmpty())
			assertTrue(cast.sent<GoogleCastControl.PlaybackRate>().isEmpty())
		}

	// cast-behavior 19
	@Test
	fun aRefusedPickSaysSoAndThePlayerKeepsItsOldValue() =
		runTest {
			val cast = casting(local = twoLanguages())
			televisionSays(cast)
			val reasons = refusals(cast)
			cast.room.cast.refusal = "cast-rate-failed-2001"

			cast.player.playbackRate(FASTER)
			runCurrent()

			assertEquals(listOf<String?>("cast-rate-failed-2001"), reasons)
			assertEquals(1.0, cast.player.playbackRate())
		}

	// cast-behavior 19
	@Test
	fun aTrackTheTelevisionDoesNotHaveIsSaidAndTakenBack() =
		runTest {
			val cast = casting(local = twoLanguages())
			cast.room.cast.senderEvents
				?.onSettings(CastReceiverSettings(tracks = emptyList()))
			runCurrent()
			val reasons = refusals(cast)

			cast.player.subtitle(cast.player.subtitles()[1])
			runCurrent()

			assertEquals(listOf<String?>("cast-tracks-failed-no-track"), reasons)
			assertEquals(null, cast.player.subtitle())
		}

	// cast-behavior 18
	@Test
	fun aVolumeChangeOnTheTelevisionShowsAtTheSenderWithoutAnEcho() =
		runTest {
			val cast = casting()
			val levels: MutableList<Int> = mutableListOf()
			val mutes: MutableList<Boolean> = mutableListOf()
			cast.player.on(CoreEvents.Volume) { levels += it.level }
			cast.player.on(CoreEvents.Mute) { mutes += it.muted }

			cast.room.cast.senderEvents
				?.onSettings(CastReceiverSettings(volume = 0.3, muted = true))
			runCurrent()

			assertEquals(listOf(30), levels)
			assertEquals(listOf(true), mutes)
			assertTrue(cast.sent<GoogleCastControl.Volume>().isEmpty())
			assertTrue(cast.sent<GoogleCastControl.Muted>().isEmpty())
		}

	// cast-behavior 18
	@Test
	fun thePlayersOwnVolumeAndMuteGoToTheTelevision() =
		runTest {
			val cast = casting()

			cast.player.volume(40)
			cast.player.mute()
			runCurrent()

			assertEquals(listOf(0.4), cast.sent<GoogleCastControl.Volume>().map { it.level })
			assertEquals(listOf(true), cast.sent<GoogleCastControl.Muted>().map { it.muted })
		}

	private fun state(positionMs: Long): ReceiverStateEvent =
		ReceiverStateEvent(
			playbackState = "playing",
			positionMs = positionMs,
			durationMs = DURATION_MS,
			itemId = null,
			itemTitle = null,
			audioTrackId = null,
			subtitleTrackId = null,
			qualityLabel = "auto",
			volumeLevel = 100,
			muted = false,
			playlistLength = 1,
			playlistActiveIndex = 0,
		)

	private companion object {
		const val TEXT_EN: Long = 1
		const val TEXT_NL: Long = 2
		const val AUDIO_EN: Long = 3
		const val AUDIO_NL: Long = 4
		const val FASTER: Double = 1.5
		const val DURATION_MS: Long = 600_000
		const val END_SECONDS: Double = 599.0
		const val INTRO_END: Double = 90.0
		const val SKIP_TO: Double = 120.0
		const val LONG_QUEUE: Int = 2000
		const val ONE_DAY_MS: Long = 86_400_000
		const val CLOCK_SLACK_SECONDS: Double = 0.5
		const val OTHER_TITLE: String = "https://media.example/another.mp4"
	}
}
