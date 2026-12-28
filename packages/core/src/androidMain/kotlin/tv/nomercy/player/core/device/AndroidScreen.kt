// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.hardware.display.DisplayManager
import android.hardware.display.HdrConversionMode
import android.os.Build
import android.view.Display

private val RANGES: Map<Int, VideoRange> =
	mapOf(
		Display.HdrCapabilities.HDR_TYPE_HDR10 to VideoRange.HDR10,
		Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS to VideoRange.HDR10_PLUS,
		Display.HdrCapabilities.HDR_TYPE_HLG to VideoRange.HLG,
		Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION to VideoRange.DOLBY_VISION,
	)

/** The HDR the screen shows in the mode it is in now. */
internal class AndroidScreen(
	private val displays: DisplayManager?,
) {
	fun facts(): ScreenFacts {
		val types: IntArray? = displays?.getDisplay(Display.DEFAULT_DISPLAY)?.hdrTypes()
		val shown: Set<VideoRange>? = types?.asList()?.mapNotNullTo(linkedSetOf()) { type -> RANGES[type] }
		val ranges: HostAnswer<Set<VideoRange>> =
			if (isForcedToSdr()) answerOf("hdrConversionMode", emptySet()) else answerOf("supportedHdrTypes", shown)
		return ScreenFacts(ranges, mapsRange(ranges))
	}

	/** Tells this screen from another one. Below Android 12 its sizes and rates have to do. */
	fun name(): String? =
		displays?.getDisplay(Display.DEFAULT_DISPLAY)?.let { display -> display.productName() ?: display.modeNames() }

	private fun Display.productName(): String? {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
		return deviceProductInfo?.run { listOf(name, manufacturerPnpId, productId, modelYear, manufactureYear) }?.toString()
	}

	private fun Display.modeNames(): String =
		supportedModes
			.map { mode -> "${mode.physicalWidth}x${mode.physicalHeight}@${mode.refreshRate}" }
			.sorted()
			.toString()

	// Measured: a screen without HDR shows HDR in normal color. A screen with another HDR type was not measured.
	private fun mapsRange(ranges: HostAnswer<Set<VideoRange>>): HostAnswer<Boolean> =
		if (ranges is HostAnswer.Known && ranges.value.isEmpty()) {
			answerOf("HDR on a screen without HDR", true)
		} else {
			HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)
		}

	private fun Display.hdrTypes(): IntArray =
		when {
			Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> mode.supportedHdrTypes
			isHdr -> hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
			else -> intArrayOf()
		}

	private fun isForcedToSdr(): Boolean {
		if (displays == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
		val conversion: HdrConversionMode? = displays.hdrConversionMode
		return conversion?.conversionMode == HdrConversionMode.HDR_CONVERSION_FORCE &&
			conversion.preferredHdrOutputType == Display.HdrCapabilities.HDR_TYPE_INVALID
	}
}
