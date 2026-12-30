// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import tv.nomercy.libass.AssFrame
import tv.nomercy.libass.AssImage
import tv.nomercy.libass.AssRenderer
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleCue
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.subtitles.SubtitleOverlayPlugin
import tv.nomercy.player.video.ui.chrome.menus.ROW_SUBTITLE
import tv.nomercy.player.video.ui.chrome.menus.ROW_SUBTITLE_OFF
import tv.nomercy.player.video.ui.chrome.menus.menuStrings
import tv.nomercy.player.video.ui.subtitles.ASS_SUBTITLE_TAG
import tv.nomercy.player.video.ui.subtitles.AssSubtitleLayer
import tv.nomercy.player.video.ui.subtitles.BurstRenderer
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class SubtitleTracksJvmTest : ChromeControlsScene() {
	// subtitles/one-off-row
	@Test
	fun manifestOffAndDisabledEntriesLeaveJustTheBuiltInOffRow() =
		runComposeUiTest {
			val stream =
				object : RecordingVideoBackend() {
					override fun subtitleTracks(): List<SubtitleTrack> =
						listOf(
							SubtitleTrack("off", "", "Off"),
							SubtitleTrack("disabled", "", "Disabled"),
							SubtitleTrack("captions", "en", "Main captions"),
						)
				}
			val player = NMVideoPlayer(stream)
			setContent {
				LaunchedEffect(player) {
					player.setup(PlayerConfig())
					player.queue(items())
					player.play()
				}
				VideoChrome(player, FormFactor.Desktop)
			}
			waitForIdle()
			mainClock.autoAdvance = false
			pressSettings()
			onNodeWithTag(ROW_SUBTITLE).performClick()
			settle()
			val off = menuStrings(Locale.current.toLanguageTag()).subtitlesOff
			onNodeWithTag(ROW_SUBTITLE_OFF).assertIsDisplayed().assertTextEquals(off)
			onNodeWithText("Main captions").assertIsDisplayed()
			onAllNodes(hasText("Off") or hasText(off)).assertCountEquals(1)
			onNodeWithText("Disabled").assertDoesNotExist()
		}

	// subtitles/style-change-applies-live
	@Test
	fun theVisibleCueGrowsAndShrinksWithoutAnotherTimeEvent() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			val overlay = SubtitleOverlayPlugin()
			setContent {
				LaunchedEffect(player) {
					player.setup(PlayerConfig())
					player.addPlugin(overlay)
				}
				VideoChrome(player, FormFactor.Desktop)
			}
			waitForIdle()
			player.emit(CoreEvents.FirstFrame, Unit)
			val line = "Held cue"
			overlay.show(listOf(SubtitleCue(text = line, plainText = line)))
			waitForIdle()
			val cue = onNodeWithText(line).assertIsDisplayed()
			val normal = cue.getUnclippedBoundsInRoot().height
			player.subtitleStyle(SubtitleStyle(fontSize = 200))
			waitForIdle()
			assertTrue(cue.getUnclippedBoundsInRoot().height > normal)
			player.subtitleStyle(SubtitleStyle(fontSize = 75))
			waitForIdle()
			assertTrue(cue.getUnclippedBoundsInRoot().height < normal)
		}

	// subtitles/ass-obeys-caption-size
	@Test
	fun increasingRendererFontScaleRepaintsTheHeldAssMask() =
		runComposeUiTest {
			val renderer = HeldMask()
			setContent {
				Box(Modifier.size(640.dp, 360.dp)) {
					AssSubtitleLayer(renderer, positionMs = { 0L })
				}
			}
			val layer = onNodeWithTag(ASS_SUBTITLE_TAG)

			fun painted(x: Int) = layer.captureToImage().toPixelMap()[x, 45].alpha > 0f
			waitUntil(timeoutMillis = TIMEOUT_MS) { painted(50) }
			assertFalse(painted(160))
			renderer.fontScale(2.0)
			waitUntil(timeoutMillis = TIMEOUT_MS) { painted(160) }
			assertTrue(painted(50))
			renderer.fontScale(1.0)
			waitUntil(timeoutMillis = TIMEOUT_MS) { !painted(160) }
			assertTrue(painted(50))
		}

	private class HeldMask : AssRenderer by BurstRenderer() {
		@Volatile
		private var scale = 1.0
		private var previous = 0

		override fun fontScale(scale: Double) {
			this.scale = scale
		}

		override fun render(timeMillis: Long): AssFrame {
			val width = (80 * scale).toInt()
			val pixels = ByteArray(width * 40) { 0xFF.toByte() }
			val mask = AssImage(40, 40, width, 40, width, 0xFFFFFF00.toInt(), pixels)
			val changed = width != previous
			previous = width
			return AssFrame(images = listOf(mask), changed = changed)
		}
	}

	private companion object {
		const val TIMEOUT_MS = 5_000L
	}
}
