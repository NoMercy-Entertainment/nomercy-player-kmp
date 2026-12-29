// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.events.LevelSwitchedPayload
import tv.nomercy.player.core.events.StreamLevelSwitchedPayload

/** Like the web player, report the first playing level and each change after it. */
internal class PlayingLevel(
	private val bus: StringEventBus,
) {
	private var previous: QualityLevel? = null
	private var previousIndex = -1

	fun restart() {
		previous = null
	}

	fun seen(
		levels: List<QualityLevel>,
		index: Int,
	) {
		val current = levels.getOrNull(index)?.takeIf { it.supported } ?: return
		val visible = levels.take(index).count { it.supported }
		val repeated = previousIndex == visible && previous?.samePicture(current) == true
		previous = current
		previousIndex = visible
		if (repeated) return

		val level = visible.toDouble()
		val label = current.label?.takeIf { it.isNotBlank() } ?: "${current.height}p"
		bus.emit(CanonicalBackendEvent.ADAPTIVE_LEVEL_SWITCHED, LevelSwitchedPayload(level))
		bus.emit(CanonicalBackendEvent.LEVEL_SWITCHED, StreamLevelSwitchedPayload(level, label))
	}

	// A bitrate that first appears after the picture is extra information about that picture.
	private fun QualityLevel.samePicture(other: QualityLevel): Boolean {
		val sameSize = height == other.height && width == other.width
		val sameEncoding = codec == other.codec && dynamicRange == other.dynamicRange
		val knownRates = bitrate > 0 && other.bitrate > 0
		val sameFormat = sameSize && sameEncoding
		return sameFormat && (!knownRates || bitrate == other.bitrate)
	}
}
