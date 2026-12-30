// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.media.MediaCodecInfo.CodecProfileLevel
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.device.InstalledDecoders
import tv.nomercy.player.core.device.ReasonCode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MEDIA = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\npart.ts\n"
private const val PART = "/part.ts"
private const val SOUND = "/sound.ts"
private const val BACKUP = "/backup.m3u8"
private const val BROKEN = "/broken.m3u8"

private fun playlist(piece: String = PART) =
	MockResponse().setBody(MEDIA.replace("part.ts", piece) + "#EXT-X-ENDLIST\n")

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownSegmentAndroidTest : PlaylistRig() {
	private val bytes = File("src/appleTest/streams/seg0.ts").readBytes()

	@BeforeTest
	fun installDecoders() {
		InstalledDecoders.forget()
		InstalledDecoders.video(MimeTypes.VIDEO_H264, CodecProfileLevel.AVCProfileBaseline, CodecProfileLevel.AVCLevel41)
		InstalledDecoders.sound(MimeTypes.AUDIO_AAC, CodecProfileLevel.AACObjectLC)
	}

	@AfterTest
	fun removeDecoders() = InstalledDecoders.forget()

	private fun part() = MockResponse().setBody(Buffer().write(bytes))

	private fun completedPieces(): List<String> {
		val pieces = mutableListOf<String>()
		video.exoPlayer.addAnalyticsListener(
			object : AnalyticsListener {
				override fun onLoadCompleted(
					eventTime: AnalyticsListener.EventTime,
					loadEventInfo: LoadEventInfo,
					mediaLoadData: MediaLoadData,
				) {
					pieces += loadEventInfo.uri.path.orEmpty()
				}
			},
		)
		return pieces
	}

	// line/multiple-waits
	@Test
	fun videoAloneCannotEndTheWaitForRequiredAudio() =
		runBlocking {
			val release = CountDownLatch(1)
			val master =
				"#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"sound\",NAME=\"main\",DEFAULT=YES,URI=\"audio.m3u8\"\n" +
					"#EXT-X-STREAM-INF:BANDWIDTH=400000,CODECS=\"avc1.42c00b,mp4a.40.2\",AUDIO=\"sound\"\nvideo.m3u8\n"
			val loaded = completedPieces()
			serve { path ->
				when (path) {
					INDEX -> MockResponse().setBody(master)
					"/video.m3u8" -> playlist()
					"/audio.m3u8" -> playlist(SOUND)
					SOUND -> if (release.await(15, TimeUnit.SECONDS)) part() else MockResponse().setResponseCode(504)
					else -> part()
				}
			}
			try {
				open()
				until { PART in loaded && requests.any { it.path == SOUND } }
				assertEquals(Player.STATE_BUFFERING, video.exoPlayer.playbackState)
			} finally {
				release.countDown()
			}
			until { video.exoPlayer.playbackState == Player.STATE_READY || failures.isNotEmpty() }
			assertEquals(emptyList(), failures)
			assertTrue(SOUND in loaded)
			assertEquals(Player.STATE_READY, video.exoPlayer.playbackState)
		}

	private fun corruptSound(): MockResponse {
		// Keep the first complete mono ADTS frame and change just its rate index from 4 to reserved 13.
		val header = byteArrayOf(-1, -15, 0x50, 0x40, 0x10, 0x3f, -4)
		val offset = (0..bytes.size - header.size).first { start -> header.indices.all { bytes[start + it] == header[it] } }
		val frame = bytes.copyOfRange(offset, offset + 129)
		frame[2] = 0x74
		val body = Buffer()
		repeat(8) { body.write(frame) }
		return MockResponse().setBody(body)
	}

	// errors/invalid-aac
	@Test
	fun aReservedAacSampleRateIsReportedAsCorruptMedia() =
		runBlocking {
			serve { corruptSound() }
			open("/sound.aac")
			until { failures.isNotEmpty() }
			assertEquals(ReasonCode.SOURCE_CORRUPT, failures.single().reason)
		}

	// line/live-missing-piece
	@Test
	fun aGrowingStreamWaitsForAPieceThatIsMissingTwice() =
		runBlocking {
			val loaded = completedPieces()
			serve { path ->
				when {
					path == INDEX -> MockResponse().setBody(MEDIA)
					requests.count { it.path == PART } <= 2 -> MockResponse().setResponseCode(404)
					else -> part()
				}
			}
			open(options = LoadOptions().apply { sourceNow = SourceNow(isMadeNow = true) })
			until { PART in loaded || failures.isNotEmpty() }

			assertEquals(emptyList(), failures)
			assertEquals(3, requests.count { it.path == PART })
		}

	// errors/abort-silent
	@Test
	fun abandoningAnOpenSegmentDoesNotFailTheReplacementFilm() =
		runBlocking {
			val replacement = "/next.m3u8"
			val nextPiece = "/next.ts"
			serve { path ->
				when (path) {
					INDEX -> playlist()
					replacement -> playlist(nextPiece)
					PART -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
					else -> part()
				}
			}
			open()
			until { requests.any { it.path == PART } }
			open(replacement)
			until { requests.any { it.path == nextPiece } && video.buffered() > 0.0 }

			assertEquals(emptyList(), failures)
			assertEquals(1, requests.count { it.path == PART })
		}

	// errors/bad-variant
	@Test
	fun aBrokenVariantLeavesTheWorkingVariantPlayable() =
		runBlocking {
			val master =
				"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=400000\n$BROKEN\n" +
					"#EXT-X-STREAM-INF:BANDWIDTH=800000\n$BACKUP\n"
			serve { path ->
				when (path) {
					INDEX -> MockResponse().setBody(master)
					BROKEN -> MockResponse().setBody("Invalid playlist")
					BACKUP -> playlist()
					else -> part()
				}
			}
			open()
			until { video.buffered() > 0.0 || failures.isNotEmpty() }

			assertTrue(requests.any { it.path == BROKEN })
			assertTrue(requests.any { it.path == BACKUP }, requests.toString())
			assertEquals(emptyList(), failures)
			assertTrue(video.buffered() > 0.0)
		}

	private fun interruptedPiece(): MockResponse {
		if (requests.count { it.path == PART } == 1) {
			return part().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
		}
		val half = bytes.size / 2
		return MockResponse()
			.setResponseCode(206)
			.setHeader("Content-Range", "bytes $half-${bytes.lastIndex}/${bytes.size}")
			.setBody(Buffer().write(bytes, half, bytes.size - half))
	}

	// line/truncated-segment
	@Test
	fun aCutConnectionIsRetriedButACompleteCorruptSegmentIsReported() =
		runBlocking {
			val loaded = completedPieces()
			val broken = "/broken.aac"
			serve { path ->
				when (path) {
					INDEX -> playlist()
					PART -> interruptedPiece()
					broken -> corruptSound()
					else -> playlist(broken)
				}
			}
			open()
			until { PART in loaded || failures.isNotEmpty() }
			assertEquals(emptyList(), failures)
			assertEquals(2, requests.count { it.path == PART })
			open("/sound.m3u8")
			until { failures.isNotEmpty() }
			assertEquals(ReasonCode.SOURCE_CORRUPT, failures.single().reason)
			assertEquals(1, requests.count { it.path == broken })
		}

	// line/shared-file
	@Test
	fun twoSegmentsInOneFilePlayInOrderFromDifferentOffsets() =
		runBlocking {
			val next = File("src/appleTest/streams/seg1.ts").readBytes()
			val total = bytes.size + next.size
			val film =
				"#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-TARGETDURATION:2\n" +
					"#EXTINF:2,\n#EXT-X-BYTERANGE:${bytes.size}@0\n$PART\n" +
					"#EXTINF:2,\n#EXT-X-BYTERANGE:${next.size}\n$PART\n#EXT-X-ENDLIST\n"
			val firstRange = "bytes=0-${bytes.lastIndex}"
			val nextRange = "bytes=${bytes.size}-${total - 1}"
			serve { path ->
				when {
					path == INDEX -> MockResponse().setBody(film)
					requests.last().getHeader("Range") == firstRange ->
						part().setResponseCode(206).setHeader("Content-Range", "bytes 0-${bytes.lastIndex}/$total")
					requests.last().getHeader("Range") == nextRange ->
						MockResponse()
							.setResponseCode(206)
							.setHeader("Content-Range", "bytes ${bytes.size}-${total - 1}/$total")
							.setBody(Buffer().write(next))
					else -> MockResponse().setResponseCode(416)
				}
			}
			open()
			until { video.buffered() > 3.5 || failures.isNotEmpty() }
			assertEquals(emptyList(), failures)
			assertEquals(listOf(firstRange, nextRange), requests.filter { it.path == PART }.map { it.getHeader("Range") })
		}

	// line/retry-bytes
	@Test
	fun aPartialPieceResumesAtTheFirstByteTheDecoderHasNotReceived() =
		runBlocking {
			val loaded = completedPieces()
			val half = bytes.size / 2
			serve { path -> if (path == INDEX) playlist() else interruptedPiece() }
			open()
			until { PART in loaded || failures.isNotEmpty() }
			val pieces = requests.filter { it.path == PART }
			assertEquals(listOf(null, "bytes=$half-"), pieces.map { it.getHeader("Range") })
			assertEquals(emptyList(), failures)
			assertEquals(1, loaded.count { it == PART })
		}
}
