// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

/** Chooses a rendition within the display and line limits. [AdaptiveLadderDriver] reads the engine. */
public object AdaptiveLadder {
	/**
	 * The rung to play now, or null when the ladder has nothing to choose from.
	 *
	 * [bandwidthBps] is what the engine measures, zero when it does not measure
	 * at all — and zero picks the bottom rung rather than the top. An engine
	 * that cannot say how fast the connection is has not said it is fast.
	 */
	public fun pick(
		levels: List<QualityLevel>,
		bandwidthBps: Int,
		paneWidthPx: Int = 0,
		paneHeightPx: Int = 0,
		displayHdr: Boolean = true,
		current: QualityLevel? = null,
	): QualityLevel? =
		choose(allowed(levels, paneWidthPx, paneHeightPx, displayHdr)) { rung ->
			val margin: Double = if (current == null || rung.above(current)) CLIMB_MARGIN else 1.0
			rung.bitrate * margin <= bandwidthBps
		}

	internal fun allowed(
		levels: List<QualityLevel>,
		paneWidthPx: Int,
		paneHeightPx: Int,
		displayHdr: Boolean,
	): List<QualityLevel> {
		val ceiling: QualityLevel? =
			SizeAbrConstraint.narrower(
				SizeAbrConstraint.abrCeiling(levels, paneWidthPx, paneHeightPx),
				HdrAbrConstraint.abrCeiling(levels, displayHdr),
			)
		val allowed: List<QualityLevel> = levels.filter { rung -> ceiling == null || rung.notAbove(ceiling) }
		return allowed.ifEmpty { listOfNotNull(levels.minWithOrNull(LADDER_ORDER)) }
	}

	internal fun pick(
		allowed: List<QualityLevel>,
		sample: BufferSample,
		current: QualityLevel?,
	): QualityLevel? {
		// mpv stops reading at a full cache. Zero then says nothing about the line.
		if (sample.bandwidth == 0.0 && sample.seconds > 0) {
			return current?.takeIf { it in allowed } ?: allowed.minWithOrNull(LADDER_ORDER)
		}
		// With no rendition or buffer yet this is the initial pick, not an upgrade.
		if (current == null && sample.seconds == 0.0) {
			return choose(allowed) { it.bitrate * CLIMB_MARGIN <= sample.bandwidth }
		}
		return choose(allowed) { rung ->
			val share: Double =
				when {
					rung == current -> bandwidthShareToStay(sample, rung.bitrate)
					current == null || rung.above(current) -> bandwidthShareToMoveUp(sample.seconds)
					else -> BANDWIDTH_SHARE_TO_STAY
				}
			rung.bitrate <= sample.bandwidth * share
		}
	}

	private fun choose(
		allowed: List<QualityLevel>,
		fits: (QualityLevel) -> Boolean,
	): QualityLevel? =
		allowed.filter { it.bitrate <= 0 || fits(it) }.maxWithOrNull(LADDER_ORDER) ?: allowed.minWithOrNull(LADDER_ORDER)

	// Height first, then bitrate — the ordering a quality menu uses, so "the
	// best rung" means the same thing to the picker and to the viewer.
	private val LADDER_ORDER = compareBy<QualityLevel> { it.height }.thenBy { it.bitrate }

	private fun QualityLevel.above(other: QualityLevel): Boolean = LADDER_ORDER.compare(this, other) > 0

	private fun QualityLevel.notAbove(other: QualityLevel): Boolean = LADDER_ORDER.compare(this, other) <= 0

	/** Margin for callers of [pick] without a buffer measurement. */
	public const val CLIMB_MARGIN: Double = 1.3
}
