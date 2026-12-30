// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.media.MediaCodecInfo.CodecProfileLevel
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.device.InstalledDecoders
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownLiveRenditionAndroidTest {
	private val feed = LiveFeed()

	@BeforeTest
	fun installDecoders() = InstalledDecoders.installHls(CodecProfileLevel.AVCProfileHigh)

	@AfterTest
	fun close() {
		feed.close()
		InstalledDecoders.forget()
	}

	// live/refresh-active
	@Test
	fun onlyTheSelectedSoundtrackKeepsRefreshingAlongsideThePicture() {
		feed.open(segment = feed::sample) { url, number ->
			val text =
				when (url.encodedPath) {
					CHANNEL -> withSoundtracks
					PICTURE -> track("video", number)
					else -> track("audio", number)
				}
			MockResponse().setBody(text)
		}
		feed.await { requests(PICTURE) >= 2 && requests(SELECTED) >= 2 }
		feed.await { feed.paths.any { it.startsWith("/audio/") } }
		assertEquals(0, requests(INACTIVE))
	}

	// live/rendition-report
	@Test
	fun changingQualityUsesTheReportForTheExactQuery() {
		feed.open(segment = feed::sample) { url, _ ->
			val text = if (url.encodedPath == CHANNEL) variants else reportedWindow(url)
			MockResponse().setBody(text)
		}
		feed.await { feed.video.qualityLevels().size >= 2 && variantRequests().isNotEmpty() }
		val first = variantRequests().first().queryParameter(QUALITY)
		val target = if (first == LOW) HIGH else LOW
		val height = if (target == HIGH) HIGH_HEIGHT else LOW_HEIGHT
		feed.video.quality(feed.video.qualityLevels().first { it.height == height })
		feed.await { variantRequests().any { it.queryParameter(QUALITY) == target } }
		val switched = variantRequests().first { it.queryParameter(QUALITY) == target }
		assertEquals("43", switched.queryParameter("_HLS_msn"))
		assertEquals("1", switched.queryParameter("_HLS_part"))
	}

	// live/frozen-rendition
	@Test
	fun aFrozenPictureSwitchesToTheRenditionThatStillAdvances() {
		val frozen = AtomicReference<String>()
		feed.open(segment = feed::sample) { url, number ->
			val quality = url.queryParameter(QUALITY)
			val text =
				if (quality == null) {
					variants
				} else {
					frozen.compareAndSet(null, quality)
					val first = if (quality == frozen.get()) 40 else 40 + number
					window(first = first).replace(",\n", ",\n$quality/")
				}
			MockResponse().setBody(text)
		}
		feed.await { variantRequests().count { it.queryParameter(QUALITY) == frozen.get() } >= STUCK_READS }
		val other = if (frozen.get() == HIGH) LOW else HIGH
		feed.await { feed.paths.any { it.startsWith("/$other/") && it.substringAfterLast('/') !in oldSegments } }
		assertTrue(feed.video.isLive())
	}

	private fun requests(path: String): Int = feed.paths.count { it == path }

	private fun variantRequests(): List<HttpUrl> = feed.requests.filter { it.encodedPath == PICTURE }

	private fun reportedWindow(url: HttpUrl): String {
		val target = if (url.queryParameter(QUALITY) == LOW) HIGH else LOW
		return window(tags = "#EXT-X-SERVER-CONTROL:CAN-BLOCK-RELOAD=YES") +
			"#EXT-X-RENDITION-REPORT:URI=\"$PICTURE?$QUALITY=other\",LAST-MSN=42,LAST-PART=0\n" +
			"#EXT-X-RENDITION-REPORT:URI=\"$PICTURE?$QUALITY=$target\",LAST-MSN=43,LAST-PART=1\n"
	}

	private fun track(
		kind: String,
		number: Int,
	): String = window(first = 39 + number).replace(",\n", ",\n$kind/")

	private companion object {
		const val PICTURE = "/picture.m3u8"
		const val SELECTED = "/selected.m3u8"
		const val INACTIVE = "/inactive.m3u8"
		const val QUALITY = "quality"
		const val LOW = "low"
		const val HIGH = "high"
		const val LOW_HEIGHT = 36
		const val HIGH_HEIGHT = 72
		const val STUCK_READS = 4
		val oldSegments = (40..43).map { "$it.ts" }
		val variants =
			"#EXTM3U\n#EXT-X-INDEPENDENT-SEGMENTS\n" +
				"#EXT-X-STREAM-INF:BANDWIDTH=60000,RESOLUTION=64x$LOW_HEIGHT,CODECS=\"avc1.64000a\"\n$PICTURE?$QUALITY=$LOW\n" +
				"#EXT-X-STREAM-INF:BANDWIDTH=120000,RESOLUTION=128x$HIGH_HEIGHT,CODECS=\"avc1.64000a\"\n$PICTURE?$QUALITY=$HIGH\n"
		val withSoundtracks =
			"#EXTM3U\n" +
				"#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Main\",DEFAULT=YES,AUTOSELECT=YES,URI=\"$SELECTED\"\n" +
				"#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Commentary\",DEFAULT=NO,URI=\"$INACTIVE\"\n" +
				"#EXT-X-STREAM-INF:BANDWIDTH=160000,CODECS=\"avc1.64000a,mp4a.40.2\",RESOLUTION=64x36,AUDIO=\"a\"\n$PICTURE\n"
	}
}
