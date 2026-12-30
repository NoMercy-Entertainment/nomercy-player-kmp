// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/**
 * Runs [AdaptiveLadder] against an engine that does not adapt.
 *
 * One tick reads the engine's own bandwidth measurement, asks the ladder what
 * should be playing, and switches only when the answer changed. Driven from
 * outside — a timer, a `timeupdate`, a resize — because a library that starts
 * its own clock is a library a consumer cannot stop, and every platform here
 * already has a tick of its own.
 *
 * MANUAL is honoured by doing nothing at all. A viewer who picked 720p has
 * picked 720p, and an adaptation loop that quietly climbs off their choice is
 * the defect this class would otherwise introduce.
 */
public class AdaptiveLadderDriver(
	private val backend: VideoBackend,
	private val displayHdr: () -> Boolean = { true },
) {
	private var paneWidthPx: Int = 0
	private var paneHeightPx: Int = 0
	private var hadBuffer = false
	private var climbed = false

	/** AUTO until a viewer chooses, which is the reference's default. */
	public var mode: QualityMode = QualityMode.AUTO
		private set

	/** What the driver last asked the engine to play. */
	public var applied: QualityLevel? = null
		private set

	/**
	 * The space the picture is drawn in.
	 *
	 * Recorded rather than acted on, because a resize arrives while the pane is
	 * still settling and switching a rendition per animation frame is a
	 * re-buffer per animation frame. The next tick applies it.
	 */
	public fun surfaceSize(
		widthPx: Int,
		heightPx: Int,
	) {
		paneWidthPx = widthPx
		paneHeightPx = heightPx
	}

	/** A viewer's choice. Null hands adaptation back. */
	internal fun resetAutomatic() {
		hadBuffer = false
		climbed = false
		applied = null
	}

	public fun choose(level: QualityLevel?) {
		resetAutomatic()
		mode = if (level == null) QualityMode.AUTO else QualityMode.MANUAL
		applied = level
		backend.quality(level)
	}

	/** Reapplying an edition can interrupt playback. Only switch when the answer changes. */
	public fun tick(): QualityLevel? {
		if (mode == QualityMode.MANUAL) return applied

		val levels: List<QualityLevel> = backend.qualityLevels().filter { it.supported }
		if (levels.isEmpty()) return null
		val pictures = levels.filter { it.height > 0 }.ifEmpty { levels }
		val allowed = AdaptiveLadder.allowed(pictures, paneWidthPx, paneHeightPx, displayHdr())
		val current: QualityLevel? = applied ?: backend.quality()
		val rate: Double = backend.playbackRate().coerceAtLeast(1.0)
		val seconds: Double = (backend.buffered() - backend.currentTime()).coerceAtLeast(0.0) / rate
		// mpv reports cache speed, without a completed piece duration or first-byte time.
		val sample = BufferSample(seconds, duration = 0.0, wait = 0.0, bandwidth = backend.bandwidthEstimate() / rate)
		val wanted = chooseAutomatic(allowed, sample, current)
		hadBuffer = hadBuffer || seconds > 0.0
		climbed = current != null && wanted != null && wanted.height > current.height
		applied = wanted
		if (wanted != null && wanted != current) backend.quality(wanted)
		return applied
	}

	private fun chooseAutomatic(
		allowed: List<QualityLevel>,
		sample: BufferSample,
		current: QualityLevel?,
	): QualityLevel? {
		if (hadBuffer && sample.seconds == 0.0) return allowed.minByOrNull { it.bitrate }
		val next = AdaptiveLadder.pick(allowed, sample, current) ?: return null
		val hold = climbed && current != null && next.height > current.height
		return if (hold && current in allowed) current else next
	}
}
