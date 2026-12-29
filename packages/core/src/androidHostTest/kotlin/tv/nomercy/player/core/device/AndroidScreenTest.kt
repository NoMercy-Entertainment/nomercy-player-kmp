// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.HdrConversionMode
import android.view.Display
import android.view.Display.HdrCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowDisplayManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The system setting that turns every HDR picture into normal color. */
@Implements(DisplayManager::class)
class ForcedToSdrDisplayManager : ShadowDisplayManager() {
	@Implementation(minSdk = 34)
	fun getHdrConversionMode(): HdrConversionMode =
		HdrConversionMode(HdrConversionMode.HDR_CONVERSION_FORCE, HdrCapabilities.HDR_TYPE_INVALID)
}

@RunWith(RobolectricTestRunner::class)
class AndroidScreenTest {
	private val displays: DisplayManager =
		ApplicationProvider.getApplicationContext<Context>().getSystemService(DisplayManager::class.java)

	private fun facts(vararg hdrTypes: Int): ScreenFacts {
		shadowOf(displays.getDisplay(Display.DEFAULT_DISPLAY))
			.setDisplayHdrCapabilities(Display.DEFAULT_DISPLAY, 1000f, 400f, 0.1f, *hdrTypes)
		return AndroidScreen(displays).facts()
	}

	private fun rangesOf(facts: ScreenFacts): Set<VideoRange> =
		assertIs<HostAnswer.Known<Set<VideoRange>>>(facts.ranges).value

	@Test
	@Config(sdk = [33])
	fun aScreenNamesEveryHdrRangeItShows() {
		val facts: ScreenFacts =
			facts(
				HdrCapabilities.HDR_TYPE_HDR10,
				HdrCapabilities.HDR_TYPE_HDR10_PLUS,
				HdrCapabilities.HDR_TYPE_HLG,
				HdrCapabilities.HDR_TYPE_DOLBY_VISION,
			)

		assertEquals(VideoRange.entries.toSet() - VideoRange.SDR, rangesOf(facts))
	}

	@Test
	@Config(sdk = [33])
	fun whatHappensToHdrThatTheScreenLacksIsOnlyKnownOnAScreenWithoutAnyHdr() {
		val normal: ScreenFacts = facts()
		assertEquals(emptySet(), rangesOf(normal))
		assertEquals(true, assertIs<HostAnswer.Known<Boolean>>(normal.mapsRange).value)

		val hlgOnly: ScreenFacts = facts(HdrCapabilities.HDR_TYPE_HLG)
		assertEquals(setOf(VideoRange.HLG), rangesOf(hlgOnly))
		assertIs<HostAnswer.NotKnown>(hlgOnly.mapsRange)
	}

	@Test
	@Config(sdk = [34], shadows = [ForcedToSdrDisplayManager::class])
	fun hdrTheUserForcesToNormalColorIsMappedAndNotRefused() {
		val forced: ScreenFacts = facts(HdrCapabilities.HDR_TYPE_HDR10)

		assertEquals(emptySet(), rangesOf(forced))
		assertEquals("hdrConversionMode", assertIs<Proof.Asked>(proofOf(forced)).question)
		assertEquals(true, assertIs<HostAnswer.Known<Boolean>>(forced.mapsRange).value)
	}

	private fun proofOf(facts: ScreenFacts): Proof = assertIs<HostAnswer.Known<Set<VideoRange>>>(facts.ranges).proof

	@Test
	@Config(sdk = [34])
	fun aDeviceWithoutADisplayManagerGivesNoAnswer() {
		val facts: ScreenFacts = AndroidScreen(null).facts()

		assertIs<HostAnswer.NotKnown>(facts.ranges)
		assertIs<HostAnswer.NotKnown>(facts.mapsRange)
	}
}
