// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemAccessLogEvent
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.accessLog
import platform.AVFoundation.currentItem
import platform.AVFoundation.preferredPeakBitRate
import platform.AVFoundation.timeControlStatus
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.dateByAddingTimeInterval
import platform.Foundation.runUntilDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private const val PIECE_SECONDS = PIECE_MS / 1_000.0
private const val HALFWAY = PIECES * PIECE_SECONDS / 2
private const val LAST_PICTURE = PIECES * PIECE_SECONDS - 0.5
private const val CLIMB_SECONDS = 3 * PIECE_SECONDS
private const val MAX_SWITCHES = 4
private const val SAMPLE_SECONDS = 0.05
private const val TIMEOUT_MS = 180_000L
private val viewerPick = QualityLevel(height = LOW, bitrate = LOW_RATE, codec = "avc1")

// The starting rungs and three-piece climb come from LineTrackSelectionTest.
// Keep the Android expectations until the simulator supplies a measured exception.
@OptIn(ExperimentalForeignApi::class)
class AVPlayerLineTest {
	@Test
	fun fastStartsAt540AndReaches720WithinThreePieces() =
		measure(QualityLine.FAST) {
			until(LAST_PICTURE)
			checkClimb()
			assertEquals(listOf(MIDDLE, HIGH), heights)
		}

	@Test
	fun slowStaysAt360WithoutStalling() =
		measure(QualityLine.SLOW) {
			until(LAST_PICTURE)
			assertEquals(listOf(LOW), heights)
			assertEquals(0, stalls())
			assertTrue(!waitedAfterStart)
		}

	@Test
	fun halfwayDropBrings720BackTo360() =
		measure(QualityLine.DROP) {
			until(LAST_PICTURE)
			checkClimb()
			assertEquals(HIGH, heightAt(HALFWAY - PIECE_SECONDS))
			assertEquals(LOW, heights.last())
			assertTrue(switches <= MAX_SWITCHES)
		}

	@Test
	fun waveringStaysWithinFourSwitchesBelow720() =
		measure(QualityLine.WAVERING) {
			until(LAST_PICTURE)
			assertEquals(LOW, heights.first())
			assertTrue(heights.all { it == LOW || it == MIDDLE })
			assertTrue(switches <= MAX_SWITCHES)
		}

	@Test
	fun startBitrateLimitAllowsOnly360ThenReleasesTheLine() =
		measure(QualityLine.FAST, LOW_RATE) {
			until(HALFWAY)
			assertEquals(LOW, heights.first())
			assertEquals(0.0, item.preferredPeakBitRate)
			assertEquals(HIGH, heights.last())
		}

	@Test
	fun viewerPickKeeps360OnTheFastLine() =
		measure(QualityLine.FAST) {
			pickLow()
			until(LAST_PICTURE)
			assertEquals(LOW, heights.last())
			assertEquals(1, heights.count { it == LOW })
			assertEquals(LOW_RATE.toDouble(), item.preferredPeakBitRate)
		}

	@Test
	fun automaticReturnsTo720AfterTheViewerPick() =
		measure(QualityLine.FAST) {
			pickLow()
			engine.quality(null)
			assertEquals(0.0, item.preferredPeakBitRate)
			until(LAST_PICTURE)
			assertEquals(HIGH, heights.last())
		}

	private fun measure(
		line: QualityLine,
		limit: Int = DEFAULT_START_BITRATE_LIMIT,
		checks: Playback.() -> Unit,
	) = withQualityServer(line) { url ->
		val engine = AVPlayerVideoBackend()
		val playback = Playback(engine)
		try {
			engine.mute()
			engine.startBitrateLimit(limit)
			runBlocking { engine.load(url, LoadOptions()) }
			playback.awaitReady()
			if (limit != DEFAULT_START_BITRATE_LIMIT) assertEquals(limit.toDouble(), playback.item.preferredPeakBitRate)
			runBlocking { engine.play() }
			playback.checks()
		} finally {
			println("$line limit=$limit $playback")
			engine.release()
		}
	}
}

private data class Picture(
	val height: Int,
	val seconds: Double,
	val elapsedMs: Long,
)

@OptIn(ExperimentalForeignApi::class)
private class Playback(
	val engine: AVPlayerVideoBackend,
) {
	private val started = TimeSource.Monotonic.markNow()
	private val changes = mutableListOf<Picture>()
	private var lastPictureTime = 0.0
	val heights: List<Int> get() = changes.map { it.height }
	val switches: Int get() = (changes.size - 1).coerceAtLeast(0)
	val item: AVPlayerItem get() = checkNotNull(engine.avPlayer.currentItem)
	var waitedAfterStart = false
		private set

	fun awaitReady() {
		while (engine.avPlayer.currentItem?.status != AVPlayerItemStatusReadyToPlay) tick()
	}

	fun until(seconds: Double) {
		do {
			tick()
			sample()
		} while (engine.currentTime() < seconds)
		assertTrue(changes.isNotEmpty(), "No picture played")
		assertTrue(changes.first().seconds < PIECE_SECONDS, "Missed the first piece")
		assertTrue(lastPictureTime >= seconds - PIECE_SECONDS, "Lost the picture at $lastPictureTime")
	}

	private fun sample() {
		if (engine.avPlayer.timeControlStatus != AVPlayerTimeControlStatusPlaying) {
			if (changes.isNotEmpty()) waitedAfterStart = true
			return
		}
		val height = engine.quality()?.height ?: return
		lastPictureTime = engine.currentTime()
		if (height != changes.lastOrNull()?.height) {
			changes += Picture(height, lastPictureTime, started.elapsedNow().inWholeMilliseconds)
		}
	}

	fun pickLow() {
		until(CLIMB_SECONDS)
		assertEquals(HIGH, heights.last())
		engine.quality(viewerPick)
		until(HALFWAY)
		assertEquals(LOW, heights.last())
	}

	fun checkClimb() {
		assertEquals(MIDDLE, heights.first())
		val higher = changes.first { it.height > MIDDLE }
		assertTrue(higher.seconds <= CLIMB_SECONDS, "$higher missed $CLIMB_SECONDS s")
	}

	fun heightAt(seconds: Double): Int = changes.last { it.seconds <= seconds }.height

	fun stalls(): Int {
		val events =
			item
				.accessLog()
				?.events
				.orEmpty()
				.filterIsInstance<AVPlayerItemAccessLogEvent>()
		val counts = events.map { it.numberOfStalls }
		check(counts.isNotEmpty() && counts.all { it >= 0 }) { "No stall measurement: $counts" }
		return counts.sumOf { it.toInt() }
	}

	private fun tick() {
		val error = engine.avPlayer.currentItem?.error
		check(error == null) { "AVPlayer failed: ${error?.localizedDescription}" }
		check(started.elapsedNow().inWholeMilliseconds < TIMEOUT_MS) { "Timed out at ${engine.currentTime()}" }
		NSRunLoop.currentRunLoop.runUntilDate(NSDate().dateByAddingTimeInterval(SAMPLE_SECONDS))
	}

	override fun toString(): String {
		val first = changes.firstOrNull() ?: return "No picture"
		val higher = changes.firstOrNull { it.height > first.height }
		val climbMs = higher?.let { it.elapsedMs - first.elapsedMs }
		return "changes=$changes firstHigherMs=$climbMs switches=$switches waited=$waitedAfterStart"
	}
}
