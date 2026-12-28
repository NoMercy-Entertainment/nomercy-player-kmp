// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.TrackSelectorResult
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.device.AndroidDeviceHost
import tv.nomercy.player.core.device.ExoSourceEvents
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.ShownPicture
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.device.VideoRange
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The I-frame line gets an id of its own, so the third variant is number 3 and not number 2. */
private val MASTER =
	"""
	#EXTM3U
	#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,CODECS="avc1.64001f"
	720/index.m3u8?token=one
	#EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=1920x1080,CODECS="avc1.640028"
	1080/index.m3u8?token=one
	#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=200000,RESOLUTION=1280x720,CODECS="avc1.64001f",URI="720/frames.m3u8"
	#EXT-X-STREAM-INF:BANDWIDTH=20000000,RESOLUTION=3840x2160,CODECS="avc1.640033"
	2160/index.m3u8?token=one
	""".trimIndent()

/** ExoPlayer with a master playlist of three variants, of which the offer of the item leaves one out. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfferedVariantsTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val server = MockWebServer()
	private val average: DefaultBandwidthMeter =
		DefaultBandwidthMeter.Builder(context).setInitialBitrateEstimate(100_000_000L).build()
	private val selector = LineTrackSelector(context, LineMeter(average, startBitrateLimit = { 100_000_000 }))

	private val small = format("0", 1280 to 720, 3_000_000)
	private val middle = format("1", 1920 to 1080, 8_000_000)
	private val large = format("3", 3840 to 2160, 20_000_000)
	private val group = TrackGroup(small, middle, large)

	private val told: MutableList<Any> = mutableListOf()
	private val events =
		ExoSourceEvents(
			host = AndroidDeviceHost(context),
			declaredRange = { VideoRange.SDR },
			emit = { _, payload -> told += payload },
			scope = CoroutineScope(Dispatchers.Unconfined),
			offered = { selector.offered },
		)

	// The screen of the test device is smaller than every variant, which leaves only the smallest one open.
	@BeforeTest
	fun startSelector() {
		selector.init({ }, average)
		selector.parameters = selector.buildUponParameters().clearViewportSizeConstraints().build()
	}

	@AfterTest
	fun shutDown() = server.shutdown()

	private fun format(
		id: String,
		size: Pair<Int, Int>,
		bitrate: Int,
	): Format =
		Format
			.Builder()
			.setId(id)
			.setSampleMimeType(MimeTypes.VIDEO_H264)
			.setWidth(size.first)
			.setHeight(size.second)
			.setAverageBitrate(bitrate)
			.setPeakBitrate(bitrate)
			.build()

	private fun version(height: Int): SourceVersion {
		val picture = VideoFacts(VideoCodec.H264, height * 16 / 9, height)
		val url = "https://example.com/master.m3u8"
		val variantUri = "$height/index.m3u8"
		return SourceVersion("v:$height", url, SourceContainer.HLS_TS, height * 4_000, picture, variantUri = variantUri)
	}

	private fun open(vararg sources: PlayableSource) {
		selector.offered.newItem(sources.toList())
		server.enqueue(MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(MASTER))
		val client = engineHttpClient(AuthHeaders(), selector.offered::listed) {}
		client
			.newCall(Request.Builder().url(server.url("/film/master.m3u8")).build())
			.execute()
			.close()
		events.newItem(isPlaylist = true)
		events.tracksChanged(tracksOf(select()))
	}

	private fun select(): TrackSelectorResult {
		val video =
			object : RendererCapabilities {
				override fun getName(): String = "video"

				override fun getTrackType(): Int = C.TRACK_TYPE_VIDEO

				override fun supportsFormat(format: Format): Int =
					RendererCapabilities.create(C.FORMAT_HANDLED, RendererCapabilities.ADAPTIVE_SEAMLESS, 0)

				override fun supportsMixedMimeTypeAdaptation(): Int = RendererCapabilities.ADAPTIVE_SEAMLESS
			}
		return selector.selectTracks(arrayOf(video), TrackGroupArray(group), MediaPeriodId("film"), Timeline.EMPTY)
	}

	private fun tracksOf(result: TrackSelectorResult): Tracks = result.tracks

	private fun openIds(): List<String?> =
		select().selections.filterNotNull().flatMap { selection ->
			(0 until selection.length()).map { index -> selection.getFormat(index).id }
		}

	@Test
	fun automaticQualityStaysInsideTheVariantsOfTheOffer() {
		open(version(1080), version(720))

		assertEquals(listOf<String?>("1", "0"), openIds())
	}

	@Test
	fun aPickOfTheViewerStillTakesARefusedVariantAndTheMenuKeepsIt() {
		open(version(1080), version(720))
		selector.parameters = selector.buildUponParameters().addOverride(TrackSelectionOverride(group, 2)).build()

		assertEquals(listOf<String?>("3"), openIds())
		assertEquals(true, tracksOf(select()).groups.single().isTrackSupported(2))
	}

	@Test
	fun withoutAnOfferOrWithoutAMatchEveryVariantIsOpen() {
		open()
		assertEquals(3, openIds().size)

		open(version(480), version(360))
		assertEquals(3, openIds().size)
	}

	@Test
	fun anotherPlaceOrLoginOfThePlaylistChangesNoName() {
		open(version(2160), version(720).copy(variantUri = "720/index.m3u8?token=two"))

		assertEquals(listOf<String?>("3"), openIds())
	}

	@Test
	fun theEventsCarryTheIdsOfTheOffer() {
		open(version(1080), version(720))
		events.bandwidthMeasured(40_000_000)
		events.loadStarted(middle)
		events.firstPicture(ShownPicture(middle, atSeconds = 2.0, isPicked = false))
		events.bandwidthMeasured(4_500_000)
		events.loadStarted(small)
		events.formatChanged(ShownPicture(small, atSeconds = 9.0, isPicked = false))
		events.measured(ReasonCode.MEASURED_BLACK_PICTURE, small, atSeconds = 12.0)

		assertEquals(listOf("v:1080"), told.filterIsInstance<SourceChosen>().map { it.id })
		assertEquals(listOf("v:1080" to "v:720"), told.filterIsInstance<SourceSwitched>().map { it.from to it.to })
		val measured = MeasuredFailure("v:720", ReasonCode.MEASURED_BLACK_PICTURE, 12.0)
		assertEquals(measured, told.last())
		assertEquals(3, told.size, "the player tells the refusals of an offer")
	}

	@Test
	fun aPieceThatIsGoneNamesTheVariantThatWasLoading() {
		open(version(1080), version(720))
		events.loadStarted(small)
		val gone = ExoPlaybackException.createForSource(IOException("test"), PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)

		val failure: MeasuredFailure? = events.offeredFailure(gone, shown = middle, atSeconds = 30.0)
		assertEquals(MeasuredFailure("v:720", ReasonCode.SOURCE_MISSING, 30.0), failure)
	}
}
