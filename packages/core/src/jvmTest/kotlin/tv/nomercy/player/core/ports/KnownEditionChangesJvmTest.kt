// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.LevelSwitchedPayload
import tv.nomercy.player.testing.TestItem
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val EDITION = "current-edition"
private const val POSITION = "time-pos"
private const val COUNT = "edition-list/count"
private const val LOW = "Bitrate: 500 kbps (h264 640x360 24 fps)"
private const val HIGH = "Bitrate: 3 Mbps (h264 1920x1080 24 fps)"

// Each poll sees one complete engine snapshot, including the instant between a seek and the first frame.
private class EditionPoll : ScheduledThreadPoolExecutor(1) {
	private var read: Runnable? = null

	override fun scheduleAtFixedRate(
		command: Runnable,
		initialDelay: Long,
		period: Long,
		unit: TimeUnit,
	): ScheduledFuture<*> {
		read = command
		return schedule({}, 0L, unit)
	}

	fun tick() = checkNotNull(read).run()
}

class KnownEditionChangesJvmTest {
	private val poll = EditionPoll()
	private val properties = mutableMapOf<String, String>()
	private val library = FakeLibMpv(builtIn = properties)
	private val engine = MpvVideoBackend(library.library, witness = null, poller = poll)
	private val player = ComposedPlayer(engine, video = engine, storage = InMemoryStorage())
	private val observed = mutableListOf<Any?>()
	private val times = mutableListOf<Any?>()
	private val first = LevelSwitchedPayload(0.0)
	private val second = LevelSwitchedPayload(1.0)

	private fun play(check: () -> Unit) =
		runBlocking {
			try {
				properties[COUNT] = "2"
				properties["edition-list/0/title"] = LOW
				properties["edition-list/1/title"] = HIGH
				properties["duration"] = "60"
				engine.on(CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED) { observed += it }
				engine.on(CanonicalBackendEvent.TIME_UPDATE) { times += it }
				player.setup()
				player.load(TestItem("film", "https://example.com/film.mkv"), LoadOptions(autoplay = true))
				at(1, 0)
				assertEquals(listOf<Any?>(first), observed)
				check()
			} finally {
				player.dispose()
			}
		}

	private fun at(
		seconds: Int,
		edition: Int,
	) {
		properties[EDITION] = edition.toString()
		properties[POSITION] = seconds.toString()
		poll.tick()
		assertEquals(seconds.toDouble(), times.lastOrNull())
	}

	// quality/rewind-event
	@Test
	fun seekingBackReportsTheEarlierPictureOnce() =
		play {
			at(30, 1)
			engine.currentTime(2.0)
			at(2, 0)
			at(3, 0)
			assertEquals(listOf<Any?>(first, second, first), observed)
		}

	// quality/no-phantom
	@Test
	fun aSeekTargetWithAnEmptyCacheCannotAnnounceANewPicture() =
		play {
			properties["paused-for-cache"] = "yes"
			properties["demuxer-cache-duration"] = "0"
			engine.currentTime(40.0)
			at(40, 1)
			val beforeData = observed.toList()
			properties["demuxer-cache-duration"] = "5"
			properties["paused-for-cache"] = "no"
			at(41, 1)
			assertEquals(listOf<Any?>(first, second), observed)
			assertEquals(listOf<Any?>(first), beforeData)
		}

	// quality/end-switch
	@Test
	fun switchingInTheLastSegmentEndsTheItemExactlyOnce() =
		play {
			val endings = mutableListOf<Any?>()
			engine.on(BackendEvents.ENDED) { endings += it }
			at(58, 0)
			engine.quality(engine.qualityLevels().last())
			assertEquals("1", library.valuesOf("edition").last())
			at(59, 1)
			properties["eof-reached"] = "yes"
			at(60, 1)
			poll.tick()
			poll.tick()
			assertEquals(1, endings.size)
			assertEquals(listOf<Any?>(first, second), observed)
		}

	// quality/frame-count
	@Test
	fun theAppCanReadFramesDroppedByTheDecoderAndDisplay() =
		play {
			properties["decoder-frame-drop-count"] = "4"
			properties["frame-drop-count"] = "3"
			properties["container-fps"] = "24"
			at(5, 0)
			at(6, 0)
			assertEquals(7.0, player.metrics().droppedFrames)
		}

	// quality/audio-only-switch
	@Test
	fun aBandwidthCollapseKeepsTheSmallestPictureInsteadOfAudioAlone() =
		play {
			properties[COUNT] = "3"
			properties["edition-list/2/title"] = "Bitrate: 64 kbps (aac 2ch 48000 Hz)"
			assertEquals(listOf(360, 1080, 0), player.qualityLevels().map { it.height })
			properties["cache-speed"] = "2000000"
			properties["demuxer-cache-time"] = "22"
			at(2, 0)
			assertEquals("1", library.valuesOf("edition").last())
			properties["cache-speed"] = "12000"
			at(3, 1)
			assertEquals("0", library.valuesOf("edition").last())
		}

	// quality/reordered-levels
	@Test
	fun aManualChoiceFollowsItsPictureAfterTheEditionsSwap() =
		play {
			val wanted = engine.qualityLevels().last()
			engine.quality(wanted)
			at(10, 1)
			assertEquals(wanted, engine.quality())
			properties["edition-list/0/title"] = HIGH
			properties["edition-list/1/title"] = LOW
			at(11, 1)
			at(12, 1)
			assertEquals("0", library.valuesOf("edition").last())
		}

	// quality/queued-choice
	@Test
	fun aManualChoiceDuringAnEditionListGapAppliesWhenItReturns() =
		play {
			val wanted = engine.qualityLevels().last()
			properties[COUNT] = "0"
			engine.quality(wanted)
			assertTrue(engine.qualityLevels().isEmpty())
			properties[COUNT] = "2"
			at(10, 0)
			at(11, 0)
			assertEquals("1", library.valuesOf("edition").last())
		}

	private fun audioGroup(vararg languages: String) {
		properties["track-list/count"] = languages.size.toString()
		languages.forEachIndexed { index, language ->
			properties["track-list/$index/type"] = "audio"
			properties["track-list/$index/lang"] = language
			properties["track-list/$index/id"] = (index + 1).toString()
			properties["track-list/$index/audio-channels"] = if (index == 0) "2" else "6"
		}
	}

	// tracks/group-change
	@Test
	fun switchingVideoGroupsReplacesTheAvailableSoundtracks() =
		play {
			audioGroup("en", "nl")
			at(2, 0)
			assertEquals(listOf("en", "nl"), engine.audioTracks().map { it.language })
			engine.quality(engine.qualityLevels().last())
			audioGroup("de", "en")
			at(10, 1)
			assertEquals(listOf<Any?>(first, second), observed)
			assertEquals(listOf("de", "en"), engine.audioTracks().map { it.language })
		}

	// tracks/keep-channels
	@Test
	fun returningToAutomaticVideoKeepsTheSelectedSurroundSound() =
		play {
			audioGroup("en", "en")
			engine.audioTrack(engine.audioTracks().single { it.channels == 6 })
			engine.quality(engine.qualityLevels().last())
			at(20, 1)
			assertEquals(6, engine.audioTrack()?.channels)
			engine.quality(null)
			at(21, 0)
			assertEquals(6, engine.audioTrack()?.channels)
			assertEquals("2", engine.audioTrack()?.id)
		}
}
