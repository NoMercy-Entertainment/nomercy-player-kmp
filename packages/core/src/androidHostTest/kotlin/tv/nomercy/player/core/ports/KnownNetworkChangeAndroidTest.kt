// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownNetworkChangeAndroidTest {
	private val average =
		DefaultBandwidthMeter
			.Builder(ApplicationProvider.getApplicationContext())
			.setInitialBitrateEstimate(C.NETWORK_TYPE_WIFI, 20_000_000L)
			.setInitialBitrateEstimate(C.NETWORK_TYPE_2G, 500_000L)
			.build()
	private var now = 0L
	private val meter = LineMeter(average, { 5_000_000 }, { now })

	private fun variant(bitrate: Int): Format =
		Format
			.Builder()
			.setSampleMimeType(MimeTypes.VIDEO_H264)
			.setAverageBitrate(bitrate)
			.build()

	private fun choose(): Int {
		val group = TrackGroup(variant(300_000), variant(3_000_000))
		val selection = LineTrackSelection(group, intArrayOf(0, 1), meter, meter)
		selection.updateSelectedTrack(0, 0, C.TIME_UNSET, emptyList(), Array(2) { MediaChunkIterator.EMPTY })
		return selection.selectedFormat.bitrate
	}

	// line/network-change
	@Test
	fun switchingToASlowCellularNetworkLowersTheVeryNextQualityChoice() {
		average.setNetworkTypeOverride(C.NETWORK_TYPE_WIFI)
		val source = PlaceholderDataSource.INSTANCE
		val request = DataSpec.Builder().setUri("https://example.com/film.ts").build()
		meter.onTransferStart(source, request, true)
		repeat(20) {
			now += 100
			meter.onBytesTransferred(source, request, true, 250_000)
		}
		meter.onTransferEnd(source, request, true)
		assertEquals(3_000_000, choose())

		average.setNetworkTypeOverride(C.NETWORK_TYPE_2G)
		assertEquals(500_000L, average.bitrateEstimate)
		assertEquals(300_000, choose())
	}
}
