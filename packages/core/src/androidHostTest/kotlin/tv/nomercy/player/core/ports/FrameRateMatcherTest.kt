// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Build
import android.view.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameRateMatcherTest {
	private class RecordingTarget : FrameRateTarget {
		val calls: MutableList<String> = mutableListOf()

		override fun setFrameRate(
			fps: Float,
			compatibility: Int,
			strategy: Int,
		) {
			calls += "rate:$fps:$compatibility:$strategy"
		}

		override fun setPreferredMode(modeId: Int) {
			calls += "mode:$modeId"
		}
	}

	private val active = PanelMode(3840, 2160, 59.94006f, 3)
	private val modes = listOf(active, PanelMode(3840, 2160, 23.976025f, 8))

	private val fixedSource = Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
	private val noPreference = Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
	private val always = Surface.CHANGE_FRAME_RATE_ALWAYS

	private fun matcher(
		target: FrameRateTarget,
		sdk: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
		isTv: Boolean = true,
	) = FrameRateMatcher(sdk, isTv, { modes }, { active }, target)

	@Test
	fun aSelectedTrackAsksTheSurfaceForItsRateOnceWithAlways() {
		val target = RecordingTarget()
		val matcher = matcher(target, isTv = false)
		matcher.onContentFrameRate(23.976f)
		matcher.onContentFrameRate(23.976f)
		assertEquals(listOf("rate:23.976:$fixedSource:$always"), target.calls)
	}

	@Test
	fun onlyARateTheScreenHasToSwitchForReadsAsAChange() {
		val target = RecordingTarget()

		assertEquals(true, matcher(target).onContentFrameRate(23.976f))
		assertEquals(false, matcher(target).onContentFrameRate(29.97f), "the panel runs a whole multiple already")
		assertEquals(false, matcher(target).onContentFrameRate(48.5f), "no mode can show this rate")
	}

	@Test
	fun androidTwelveAsksTheSurfaceToo() {
		val target = RecordingTarget()
		matcher(target, sdk = Build.VERSION_CODES.S).onContentFrameRate(25f)
		assertEquals(listOf("rate:25.0:$fixedSource:$always"), target.calls)
	}

	@Test
	fun clearingTellsTheSurfaceTheRateIsGone() {
		val target = RecordingTarget()
		val matcher = matcher(target, isTv = false)
		matcher.onContentFrameRate(23.976f)
		matcher.clear()
		assertEquals("rate:0.0:$noPreference:$always", target.calls.last())
		assertEquals(2, target.calls.size)
	}

	@Test
	fun clearingTheWindowRequestResetsThePreferredMode() {
		val target = RecordingTarget()
		val matcher = matcher(target, sdk = Build.VERSION_CODES.R)
		matcher.onContentFrameRate(23.976f)
		matcher.clear()
		assertEquals(listOf("mode:8", "mode:0"), target.calls)
	}

	@Test
	fun clearingWithNothingAskedIsSilent() {
		val target = RecordingTarget()
		matcher(target).clear()
		assertTrue(target.calls.isEmpty())
	}

	@Test
	fun androidTenAndElevenOnATvAskTheWindowForTheMatchingMode() {
		val target = RecordingTarget()
		matcher(target, sdk = Build.VERSION_CODES.Q).onContentFrameRate(23.976f)
		matcher(target, sdk = Build.VERSION_CODES.R).onContentFrameRate(23.976f)
		assertEquals(listOf("mode:8", "mode:8"), target.calls)
	}

	@Test
	fun androidTenAndElevenOnAPhoneAreLeftAlone() {
		val target = RecordingTarget()
		matcher(target, sdk = Build.VERSION_CODES.R, isTv = false).onContentFrameRate(23.976f)
		assertTrue(target.calls.isEmpty())
	}

	@Test
	fun androidNineAndOlderAreLeftAlone() {
		val target = RecordingTarget()
		matcher(target, sdk = Build.VERSION_CODES.P).onContentFrameRate(23.976f)
		assertTrue(target.calls.isEmpty())
	}

	// A surface with no running frames is not listened to, so a film held before its
	// first frame would only see the screen switch after it started.
	@Test
	fun aTvThatMayGoBlackIsAskedThroughTheWindowTooSoItSwitchesWhileTheFilmWaits() {
		val target = RecordingTarget()
		val matcher = matcher(target)

		matcher.onContentFrameRate(23.976f)
		matcher.clear()

		assertEquals(
			listOf("rate:23.976:$fixedSource:$always", "mode:8", "rate:0.0:$noPreference:$always", "mode:0"),
			target.calls,
		)
	}

	@Test
	fun aRateNoModeShowsGivesTheWindowBack() {
		val target = RecordingTarget()
		val matcher = matcher(target)

		matcher.onContentFrameRate(23.976f)
		matcher.onContentFrameRate(25f)

		assertEquals("mode:0", target.calls.last())
	}

	@Test
	fun aPhoneIsAskedThroughTheSurfaceOnly() {
		val target = RecordingTarget()
		matcher(target, isTv = false).onContentFrameRate(23.976f)
		assertEquals(listOf("rate:23.976:$fixedSource:$always"), target.calls)
	}

	@Test
	fun aRatelessVideoAsksNothing() {
		val target = RecordingTarget()
		matcher(target).onContentFrameRate(0f)
		assertTrue(target.calls.isEmpty())
	}
}
