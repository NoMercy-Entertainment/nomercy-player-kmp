// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.gapless

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PreventReason
import tv.nomercy.player.core.player.RepeatState
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugins.audio.audioFocusPlugin
import tv.nomercy.player.core.ports.AlwaysGrantedAudioFocus
import tv.nomercy.player.core.ports.NoSystemTransport
import tv.nomercy.player.music.connect.FakeMusicConnectChannel
import tv.nomercy.player.music.connect.MusicConnectPlugin
import tv.nomercy.player.music.connect.MusicPlayerState
import tv.nomercy.player.music.item.MusicPlaylistItem
import tv.nomercy.player.music.queue.AutoAdvanceOptions
import tv.nomercy.player.music.queue.AutoAdvancePlugin
import tv.nomercy.player.music.session.MusicMediaSessionPlugin
import tv.nomercy.player.testing.FakeLogger
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class QueueFadesTest {
	private val fade = AutoAdvanceOptions(crossfade = true, crossfadeDuration = 3.0)

	private suspend fun TestScope.connect(
		rig: GaplessRig<SlotEngine>,
		channel: FakeMusicConnectChannel,
	) {
		val scope = backgroundScope + UnconfinedTestDispatcher(testScheduler)
		rig.player.addPlugin(MusicConnectPlugin(rig.player, channel, scope))
		rig.settle()
	}

	// line-start/connect-crossfade-guard-stuck
	@Test
	fun reconnectingDuringAFadeStillLetsTheServerPickAnotherTrack() =
		runTest {
			val rig = gaplessRig(SlotEngine(), opts = null, autoStart = false)
			val channel = FakeMusicConnectChannel()
			connect(rig, channel)
			rig.register(fade)
			val playing =
				MusicPlayerState(
					deviceId = channel.deviceId,
					seq = 1,
					item = TestItem("a"),
					playlist = listOf(TestItem("b"), TestItem("c")),
					isPlaying = true,
					durationMs = 200_000,
				)
			channel.broadcast(playing)
			rig.settle()
			rig.tickToRemaining(2.5)
			rig.pass(1_000)
			assertTrue(rig.player.isTransitioning())
			rig.player.removePluginById(MusicConnectPlugin.Manifest.id)
			val reconnected = FakeMusicConnectChannel()
			connect(rig, reconnected)
			rig.pass(4_000)
			reconnected.broadcast(playing.copy(seq = 2, item = TestItem("c"), playlist = emptyList()))
			rig.settle()
			assertEquals("c", rig.player.item()?.id)
			assertEquals(listOf("c"), rig.engine.audible())
		}

	// sound-queue/video-start-stops-music-elsewhere
	@Test
	fun startingVideoPausesLocalMusicWithoutSendingAPauseToTheRemoteSession() =
		runTest {
			val music = gaplessRig(SlotEngine(), autoStart = false)
			val video = ComposedPlayer(backend = GaplessEngine(), scope = backgroundScope)
			video.setup()
			val channel = FakeMusicConnectChannel()
			connect(music, channel)
			try {
				music.player.addPlugin(audioFocusPlugin(music.player, backgroundScope, openPort = { AlwaysGrantedAudioFocus }))
				video.addPlugin(audioFocusPlugin(video, backgroundScope, openPort = { AlwaysGrantedAudioFocus }))
				music.player.playItem("a")
				music.settle()
				assertEquals(listOf("a"), music.engine.audible())
				video.playNow(listOf(TestItem("episode")))
				music.settle()
				assertEquals(emptyList(), music.engine.audible())
				video.pause()
				music.player.play()
				music.settle()
				assertEquals(listOf("a"), music.engine.audible())
				channel.broadcast(MusicPlayerState(deviceId = "other", seq = 1, item = TestItem("remote"), isPlaying = true))
				music.settle()
				assertEquals("remote", music.player.item()?.id)
				channel.sent.clear()
				video.play()
				music.settle()
				assertEquals(emptyList(), music.engine.audible())
				assertEquals(emptyList(), channel.sent)
			} finally {
				video.dispose()
				music.player.dispose()
			}
		}

	// sound-queue/fade-boundary-late-wrong-cursor
	@Test
	fun editingTheQueueDuringRepeatArmsBothUpcomingBoundaries() =
		runTest {
			val rig = gaplessRig(ids = listOf("a", "b", "c", "d"), opts = fade)
			rig.player.repeatState(RepeatState.ONE)
			rig.tickToRemaining(9.0)
			rig.player.queueRemove("b")
			rig.player.repeatState(RepeatState.OFF)
			rig.tickToRemaining(3.1)
			assertEquals(emptyList(), rig.engine.fades())
			rig.tickToRemaining(3.0)
			assertEquals("c", rig.player.item()?.id)
			assertEquals(1, rig.player.index())
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(3.0)
			assertEquals("d", rig.player.item()?.id)
			assertEquals(listOf("fade:3000", "fade:3000"), rig.engine.fades())
		}

	// sound-queue/fade-gapless-refusal-swallowed
	@Test
	fun aRefusedAutomaticAdvanceLogsTheReasonAndKeepsTheTrack() =
		runTest {
			val logger = FakeLogger()
			val engine = GaplessEngine()
			val player = ComposedPlayer(backend = engine, scope = backgroundScope, logger = logger)
			player.setup()
			player.addPlugin(AutoAdvancePlugin(player))
			player.playNow(listOf(TestItem("first"), TestItem("next")))
			player.on(CoreEvents.BeforeNext) { it.preventDefault() }
			testScheduler.runCurrent()
			logger.lines.clear()
			engine.end()
			testScheduler.runCurrent()
			assertEquals("first", player.item()?.id)
			val logged = logger.allLines()
			assertTrue(logged.any { PreventReason.ListenerPrevented in it }, logged.toString())
		}

	// sound-queue/fade-preload-races-plugin
	@Test
	fun zeroFadeWarmsOneTrackAndKeepsTheCurrentOneAudibleUntilTheEnd() =
		runTest {
			val rig = preparingRig(opts = AutoAdvanceOptions(prepareNext = true, crossfadeDuration = 0.0))
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(4.0)
			rig.tickToRemaining(0.1)
			assertEquals(listOf("a"), rig.engine.audible())
			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			rig.end()
			assertEquals(listOf("b"), rig.engine.audible())
			assertEquals(listOf("load:a@0"), rig.engine.loads())
			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
		}

	private class Song(
		override val id: String,
		override val name: String,
	) : MusicPlaylistItem {
		override val url = "https://example.com/$id"
		override val title = name
		override val image = "https://example.com/$id.jpg"
	}

	// sound-queue/fade-song-info-late
	@Test
	fun theLockScreenShowsTheIncomingTitleAndCoverDuringTheOverlap() =
		runTest {
			val rig = gaplessRig(SlotEngine(), ids = emptyList(), opts = fade, start = "a", autoStart = false)
			val commands = PlayerTransportCommands(rig.player, backgroundScope)
			val session = MusicMediaSessionPlugin(commands) { NoSystemTransport() }
			rig.player.addPlugin(session)
			val outgoing = Song("a", "Dawn")
			val incoming = Song("b", "Blue Sky")
			rig.player.queue(listOf(outgoing, incoming))
			rig.player.item("a", autoplay = true)
			rig.settle()
			assertEquals("Dawn", session.metadata()?.title)
			rig.tickToRemaining(3.0)
			rig.pass(100)
			assertEquals(listOf("a", "b"), rig.engine.audible())
			assertEquals(incoming.name, session.metadata()?.title)
			assertEquals(incoming.image, session.metadata()?.artworkUrl)
			assertEquals(outgoing.id, rig.player.item()?.id)
			rig.player.cancelCrossfade()
			rig.settle()
			assertEquals(listOf(outgoing.id), rig.engine.audible())
			assertEquals(outgoing.name, session.metadata()?.title)
			assertEquals(outgoing.image, session.metadata()?.artworkUrl)
		}

	// sound-queue/seek-back-clears-failed-fade
	@Test
	fun seekingBackAfterAFailedFadeAllowsTheNextApproachToAdvance() =
		runTest {
			val rig = gaplessRig(opts = fade)
			rig.engine.secondaryFailure = IllegalStateException("standby unavailable")
			rig.tickToRemaining(2.5)
			assertEquals(listOf("secondary:b"), rig.engine.secondaries())
			assertEquals("a", rig.player.item()?.id)
			rig.engine.secondaryFailure = null
			rig.player.time(50.0)
			rig.tickToRemaining(150.0)
			rig.tickToRemaining(9.0)
			rig.tickToRemaining(2.5)
			if (rig.engine.fades().isEmpty()) rig.end()
			assertEquals("b", rig.player.item()?.id)
			assertEquals(1, rig.engine.fades().size + rig.engine.loads().count { it == "load:b@1" })
		}

	// sound-queue/fade-synced-settings-not-used
	@Test
	fun changingSettingsInPlaceSwitchesFromGaplessToTheChosenFadeAndBack() =
		runTest {
			val rig = preparingRig()
			val plugin = requireNotNull(rig.plugin)
			plugin.configure(fade.copy(crossfadeDuration = 5.0))
			rig.tickToRemaining(5.0)
			assertEquals(listOf("fade:5000"), rig.engine.fades())
			rig.pass(6_000)
			assertEquals("b", rig.player.item()?.id)
			plugin.configure(AutoAdvanceOptions(prepareNext = true))
			rig.tickToRemaining(9.0)
			assertEquals("c", rig.engine.standby?.track)
			rig.tickToRemaining(2.0)
			assertEquals(listOf("b"), rig.engine.audible())
			rig.end()
			assertEquals(listOf("c"), rig.engine.audible())
		}
}
