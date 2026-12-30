// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.nomercy.player.core.events.SubtitleCueChange
import java.io.InterruptedIOException
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownStreamCaptionsAndroidTest {
	private val video = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
	private val player = video.exoPlayer
	private val requests = ConcurrentLinkedQueue<String>()
	private var lines = emptyList<String>()
	private var nearWrap = false
	private val releaseSegment = CountDownLatch(1)
	private val canceled = CountDownLatch(1)
	private var holdSegment = false
	private val picture = requireNotNull(javaClass.getResourceAsStream("/skewed-hls/video0.ts")).use { it.readBytes() }

	@AfterTest
	fun release() {
		releaseSegment.countDown()
		video.release()
		shadowOf(Looper.getMainLooper()).idle()
	}

	// subtitles/large-clock
	@Test
	fun aTransportClockNearWrapKeepsTheOpeningLineInTheFirstScene() {
		nearWrap = true
		open()
		assertOpeningLine()
	}

	// subtitles/timestamp-map
	@Test
	fun aDiscontinuityUsesTheNextSegmentsOwnTimestampMap() {
		open()
		assertOpeningLine()
		assertEquals(listOf("Scene 1"), linesAt(5500L))
	}

	// subtitles/restore-pruned
	@Test
	fun seekingBackRefetchesTheDiscardedOpeningCaption() {
		open()
		assertOpeningLine()
		assertEquals(listOf("Scene 20"), linesAt(DISTANT_SCENE_MS))
		val before = requests.count { it == FIRST_FILE }
		assertOpeningLine()
		assertTrue(requests.count { it == FIRST_FILE } > before)
	}

	// subtitles/unload
	@Test
	fun turningOffStreamedCaptionsStopsRequestsForLaterSegments() {
		open()
		assertOpeningLine()
		video.subtitleTrack(null)
		await { video.subtitleTrack() == null }
		requests.clear()
		assertEquals(emptyList(), linesAt(DISTANT_SCENE_MS))
		assertTrue("20.ts" in requests)
		assertEquals(emptyList(), requests.filter { it.endsWith(".vtt") })
	}

	// subtitles/cancel-download
	@Test
	fun turningOffCaptionsCancelsThePendingSegment() {
		holdSegment = true
		open()
		await { FIRST_FILE in requests }
		assertEquals(1L, canceled.count)
		video.subtitleTrack(null)
		await { canceled.count == 0L }
		assertNull(video.subtitleTrack())
	}

	private fun open() {
		video.on(CanonicalBackendEvent.SUBTITLE_CUE) { report ->
			if (report is SubtitleCueChange) lines = report.cues.map { it.plainText }
		}
		val source = mediaSourceFactory({ ByteArrayDataSource(::bytes) }, allowPendingSegments = false)
		player.setMediaSource(source.createMediaSource(MediaItem.fromUri("https://example.com/master.m3u8")))
		player.prepare()
		await { video.subtitleTracks().isNotEmpty() }
		video.subtitleTrack(video.subtitleTracks().single())
		await { video.subtitleTrack() != null }
	}

	private fun assertOpeningLine() {
		assertEquals(listOf("Scene 0"), linesAt(1500L))
	}

	private fun linesAt(position: Long): List<String> {
		player.seekTo(position)
		await { player.playbackState == Player.STATE_READY && player.currentPosition == position }
		if (video.subtitleTrack() != null) await { lines.isNotEmpty() }
		return lines
	}

	private fun await(condition: () -> Boolean) {
		val deadline = System.nanoTime() + TIMEOUT_NS
		do {
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
			shadowOf(player.playbackLooper).idleFor(Duration.ofMillis(10))
			assertNull(player.playerError)
		} while (!condition() && System.nanoTime() < deadline)
		val state = "Player state ${player.playbackState} at ${player.currentPosition}"
		assertTrue(condition(), "$state, lines $lines, requests $requests")
	}

	private fun bytes(uri: Uri): ByteArray {
		val file = requireNotNull(uri.lastPathSegment)
		requests.add(file)
		if (holdSegment && file == FIRST_FILE) waitForCancellation()
		if (file.endsWith(".ts")) return picture
		val text =
			when (file) {
				"master.m3u8" -> MASTER
				"video.m3u8" -> playlist("ts")
				"words.m3u8" -> playlist("vtt")
				else -> segment(file.substringBefore('.').toInt())
			}
		return text.encodeToByteArray()
	}

	private fun waitForCancellation() {
		try {
			check(releaseSegment.await(15, TimeUnit.SECONDS)) { "Caption request timed out" }
		} catch (interrupted: InterruptedException) {
			canceled.countDown()
			throw InterruptedIOException("Caption request canceled").apply { initCause(interrupted) }
		}
	}

	private fun playlist(extension: String): String =
		buildString {
			appendLine("#EXTM3U")
			appendLine("#EXT-X-TARGETDURATION:4")
			repeat(SCENES) { index ->
				if (index > 0) appendLine("#EXT-X-DISCONTINUITY")
				appendLine("#EXTINF:4.000,")
				appendLine("$index.$extension")
			}
			appendLine("#EXT-X-ENDLIST")
		}

	// Each picture starts at 360000 ticks. One map starts a second before the 33-bit clock wraps.
	private fun segment(index: Int): String {
		val clock = if (nearWrap) "8589844592" else "360000"
		val local = if (index == 1) "10" else "00"
		val range =
			when {
				nearWrap -> "00:06.000 --> 00:08.000"
				index == 1 -> "00:11.000 --> 00:13.000"
				else -> "00:01.000 --> 00:03.000"
			}
		return "WEBVTT\nX-TIMESTAMP-MAP=LOCAL:00:00:$local.000,MPEGTS:$clock\n\n$range\nScene $index\n"
	}

	private companion object {
		const val FIRST_FILE = "0.vtt"
		const val SCENES = 24
		const val DISTANT_SCENE_MS = 81500L
		const val TIMEOUT_NS = 5_000_000_000L
		val MASTER =
			"""
			#EXTM3U
			#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",URI="words.m3u8"
			#EXT-X-STREAM-INF:BANDWIDTH=60000,CODECS="avc1.64000a",RESOLUTION=64x36,SUBTITLES="subs"
			video.m3u8
			""".trimIndent()
	}
}
