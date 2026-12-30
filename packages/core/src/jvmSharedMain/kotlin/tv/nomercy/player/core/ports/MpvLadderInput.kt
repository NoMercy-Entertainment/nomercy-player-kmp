// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.ReasonCode

internal const val AUTOMATIC_EDITION = "auto"

// The ladder samples cache speed every poll. Other readers still get mpv's instantaneous rate.
internal class MpvLadderInput(
	private val backend: VideoBackend,
	private val pollMs: Long,
	private val select: (String) -> Unit,
) : VideoBackend by backend {
	val driver = AdaptiveLadderDriver(this)
	private var selectedEdition: Int? = null
	private var rates = PieceRates()
	private var refusedHeight: Int? = null

	@Synchronized
	fun reset() {
		rates = PieceRates()
		refusedHeight = null
		selectedEdition = null
		if (driver.mode == QualityMode.AUTO) driver.resetAutomatic()
	}

	@Synchronized
	fun observe(payload: Any) {
		if (payload !is MeasuredFailure || payload.reason != ReasonCode.MEASURED_DROPPED_FRAMES) return
		val height = backend.quality()?.height ?: return
		if (height > 0) refusedHeight = minOf(refusedHeight ?: height, height)
	}

	fun update(paused: Boolean) {
		if (driver.mode == QualityMode.MANUAL) {
			driver.applied?.let { quality(it) }
		} else if (!paused) {
			driver.tick()
		}
	}

	@Synchronized
	override fun quality(level: QualityLevel?) {
		val index = level?.let { QualityMatcher.match(it, backend.qualityLevels()) }
		// An edition write resets the demuxer. Reapply a pin only when its index changes.
		if (level != null && index == selectedEdition) return
		selectedEdition = index
		if (index != null || level == null) select(index?.toString() ?: AUTOMATIC_EDITION)
	}

	@Synchronized
	override fun qualityLevels(): List<QualityLevel> {
		val levels = backend.qualityLevels()
		val limit = refusedHeight ?: return levels
		return levels.filter { it.supported && it.height in 1 until limit }.ifEmpty { levels }
	}

	@Synchronized
	override fun bandwidthEstimate(): Int {
		val current = backend.bandwidthEstimate()
		if (current == 0) return 0
		val bytes = current * pollMs / BITS_PER_BYTE / MILLIS_PER_SECOND
		rates.record(bytes, pollMs)
		// React to a drop immediately, but require sustained headroom for an upgrade.
		return minOf(current, rates.bandwidth?.toInt() ?: current)
	}

	private companion object {
		const val BITS_PER_BYTE = 8
		const val MILLIS_PER_SECOND = 1_000
	}
}
