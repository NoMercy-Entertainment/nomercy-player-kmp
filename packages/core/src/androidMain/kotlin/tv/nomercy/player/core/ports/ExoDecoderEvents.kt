// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.decoder.DecoderInputBuffer.InsufficientCapacityException
import androidx.media3.exoplayer.analytics.AnalyticsListener
import tv.nomercy.player.core.device.Part

internal class ExoDecoderEvents(
	private val bus: StringEventBus,
) : AnalyticsListener {
	override fun onAudioCodecError(
		eventTime: AnalyticsListener.EventTime,
		audioCodecError: Exception,
	): Unit = reportSkippedSample(eventTime, audioCodecError, Part.SOUND_DECODER)

	override fun onVideoCodecError(
		eventTime: AnalyticsListener.EventTime,
		videoCodecError: Exception,
	): Unit = reportSkippedSample(eventTime, videoCodecError, Part.VIDEO_DECODER)

	private fun reportSkippedSample(
		time: AnalyticsListener.EventTime,
		error: Exception,
		part: Part,
	) {
		// MediaCodecRenderer skips an oversized sample and resumes at a key frame.
		// Other codec errors can lead to fallback or a separate onPlayerError.
		if (error !is InsufficientCapacityException) return
		if (time.mediaPeriodId != time.currentMediaPeriodId) return
		val seconds = time.eventPlaybackPositionMs.toDouble() / C.MILLIS_PER_SECOND
		bus.emit(CanonicalBackendEvent.SOURCE_DAMAGED, Damage(seconds, part))
	}
}
