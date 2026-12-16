// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.hardware.display.DisplayManager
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

	private fun matcher(
		target: FrameRateTarget,
		sdk: Int = 34,
		preference: Int = DisplayManager.MATCH_CONTENT_FRAMERATE_ALWAYS,
	) = FrameRateMatcher(sdk, { preference }, { modes }, { active }, target)

	@Test
	fun aSelectedTrackAsksTheSurfaceForItsRateOnce() {
		val target = RecordingTarget()
		val matcher = matcher(target)
		matcher.onContentFrameRate(23.976f)
		matcher.onContentFrameRate(23.976f)
		assertEquals(listOf("rate:23.976:1:1"), target.calls)
	}

	@Test
	fun clearingTellsTheSurfaceTheRateIsGone() {
		val target = RecordingTarget()
		val matcher = matcher(target)
		matcher.onContentFrameRate(23.976f)
		matcher.clear()
		assertEquals("rate:0.0:0:1", target.calls.last())
		assertEquals(2, target.calls.size)
	}

	@Test
	fun clearingWithNothingAskedIsSilent() {
		val target = RecordingTarget()
		matcher(target).clear()
		assertTrue(target.calls.isEmpty())
	}

	@Test
	fun aViewerWhoSaidNeverIsNotAsked() {
		val target = RecordingTarget()
		matcher(target, preference = DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER).onContentFrameRate(23.976f)
		assertTrue(target.calls.isEmpty())
	}

	@Test
	fun seamlessOnlyAsksForSeamlessOnly() {
		val target = RecordingTarget()
		matcher(target, preference = DisplayManager.MATCH_CONTENT_FRAMERATE_SEAMLESSS_ONLY).onContentFrameRate(25f)
		assertEquals(listOf("rate:25.0:1:0"), target.calls)
	}

	@Test
	fun androidElevenAndOlderAskTheWindowForTheMatchingMode() {
		val target = RecordingTarget()
		matcher(target, sdk = 30).onContentFrameRate(23.976f)
		assertEquals(listOf("mode:8"), target.calls)
	}

	@Test
	fun aRatelessVideoAsksNothing() {
		val target = RecordingTarget()
		matcher(target).onContentFrameRate(0f)
		assertTrue(target.calls.isEmpty())
	}
}
