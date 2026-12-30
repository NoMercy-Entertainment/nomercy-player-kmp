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
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.TrackSelectorResult
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.core.app.ApplicationProvider
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.device.VariantCodecs

private const val ANY_BITRATE = 100_000_000

/** A renderer with a decoder chip that plays every variant. */
@OptIn(UnstableApi::class)
internal object EveryVideo : RendererCapabilities {
	override fun getName(): String = "video"

	override fun getTrackType(): Int = C.TRACK_TYPE_VIDEO

	override fun supportsFormat(format: Format): Int =
		RendererCapabilities.create(
			C.FORMAT_HANDLED,
			RendererCapabilities.ADAPTIVE_SEAMLESS,
			RendererCapabilities.TUNNELING_NOT_SUPPORTED,
			RendererCapabilities.HARDWARE_ACCELERATION_SUPPORTED,
			RendererCapabilities.DECODER_SUPPORT_PRIMARY,
		)

	override fun supportsMixedMimeTypeAdaptation(): Int = RendererCapabilities.ADAPTIVE_SEAMLESS
}

/** The selector of an engine on a device that answers nothing. */
@OptIn(UnstableApi::class)
internal fun trackSelector(
	average: DefaultBandwidthMeter,
	codecs: VariantCodecs = VariantCodecs(UnaskedDeviceHost),
): LineTrackSelector {
	val context: Context = ApplicationProvider.getApplicationContext()
	return LineTrackSelector(context, LineMeter(average, startBitrateLimit = { ANY_BITRATE }), codecs)
}

@OptIn(UnstableApi::class)
internal fun LineTrackSelector.selectFrom(variants: TrackGroup): TrackSelectorResult =
	selectTracks(arrayOf(EveryVideo), TrackGroupArray(variants), MediaPeriodId("film"), Timeline.EMPTY)

/** The variants the engine may step between. */
@OptIn(UnstableApi::class)
internal fun TrackSelectorResult.openIds(): List<String?> =
	selections.filterNotNull().flatMap { selection ->
		(0 until selection.length()).map { index -> selection.getFormat(index).id }
	}
