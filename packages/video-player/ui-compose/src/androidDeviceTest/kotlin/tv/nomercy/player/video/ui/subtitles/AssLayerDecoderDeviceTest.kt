// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tv.nomercy.player.video.ass.AssDeviceScripts
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val HELD_FRAME_MS = 8080L
private const val RED_SECONDS = 8.03
private const val BLUE_SECONDS = 8.08
private const val GREEN_SECONDS = 8.13
private const val BLANK_SECONDS = 8.18
private const val BEFORE_RED_SECONDS = 8.029999
private const val LATCH_TIMEOUT_SECONDS = 10L

class AssLayerDecoderDeviceTest {
	@get:Rule
	val compose = createComposeRule()

	@Test
	fun pixelsFollowTheDecoderAcrossReleaseAndBackwardSeek() {
		val renderer = deviceRenderer()
		val original = HeldFrames()
		val active = mutableStateOf<HeldFrames?>(original)
		try {
			renderer.loadTrack(AssDeviceScripts.BOUNDARIES)
			compose.setContent {
				Box(Modifier.fillMaxSize().background(Color.Black).testTag(SCREEN_TAG)) {
					active.value?.let { source ->
						AssSubtitleLayer(renderer, { 0L }, Modifier.fillMaxSize(), frames = source)
					}
				}
			}
			followCuesWithAHeldRelease(original)
			seekBackWhileAPictureWaits(original, active)
		} finally {
			active.value?.decoder?.retire()
			compose.runOnIdle { active.value = null }
			compose.waitForIdle()
			renderer.release()
		}
	}

	private fun followCuesWithAHeldRelease(frames: HeldFrames) {
		frames.decoder.announce(RED_SECONDS, 0)
		compose.awaitCenterColor(Color.Red)
		frames.decoder.announce(BLUE_SECONDS, 0)
		assertTrue(frames.pending.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))
		assertEquals(Color.Red.toArgb(), compose.centerColor())
		frames.release.complete(Unit)
		compose.awaitCenterColor(Color.Blue)
		frames.decoder.announce(GREEN_SECONDS, 0)
		compose.awaitCenterColor(Color.Green)
		frames.decoder.announce(BLANK_SECONDS, 0)
		compose.awaitCenterColor(Color.Black)
	}

	private fun seekBackWhileAPictureWaits(
		original: HeldFrames,
		active: androidx.compose.runtime.MutableState<HeldFrames?>,
	) {
		val afterSeek = HeldFrames()
		original.decoder.retire()
		compose.runOnIdle { active.value = afterSeek }
		afterSeek.decoder.announce(RED_SECONDS, 0)
		compose.awaitCenterColor(Color.Red)
		afterSeek.decoder.announce(BLUE_SECONDS, 0)
		assertTrue(afterSeek.pending.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))

		// Switch while a blue picture is waiting. The retired timeline
		// must never publish over the new green picture.
		val next = HeldFrames()
		afterSeek.decoder.retire()
		compose.runOnIdle { active.value = next }
		next.decoder.announce(GREEN_SECONDS, 0)
		compose.awaitCenterColor(Color.Green)
		afterSeek.release.complete(Unit)
		compose.waitForIdle()
		assertEquals(Color.Green.toArgb(), compose.centerColor())
		next.decoder.announce(BEFORE_RED_SECONDS, 0)
		compose.awaitCenterColor(Color.Black)
	}

	private class HeldFrames(
		val decoder: DecoderFrames = DecoderFrames(),
	) : AssFrameSource by decoder {
		val pending = CountDownLatch(1)
		val release = CompletableDeferred<Unit>()

		override suspend fun awaitRelease(tick: AssFrameTick) {
			if (tick.timeMs == HELD_FRAME_MS) {
				pending.countDown()
				release.await()
			}
			decoder.awaitRelease(tick)
		}
	}
}
