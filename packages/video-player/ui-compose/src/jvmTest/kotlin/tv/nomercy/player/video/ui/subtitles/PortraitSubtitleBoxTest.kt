// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import tv.nomercy.libass.AssRenderer
import tv.nomercy.libass.AssSize
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleCue
import tv.nomercy.player.core.events.SubtitleCueChange
import tv.nomercy.player.core.ports.VideoSize
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.ChromeTestItem
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// A picture across a portrait pane; no cue may be drawn above or below it.
@OptIn(ExperimentalTestApi::class)
class PortraitSubtitleBoxTest {
	private val backend = SizedBackend(VideoSize(1920, 1080))
	private val player = NMVideoPlayer(backend)
	private var mounted: Boolean by mutableStateOf(true)

	@Test
	fun aFourByThreeScriptStaysOnAWidescreenPicture() =
		runComposeUiTest {
			val renderer = ScriptRenderer(FOUR_BY_THREE)
			show(renderer)

			awaitBox(renderer, WIDESCREEN_BOX)
			assertEquals(AssSize(1920, 1080), renderer.storageSize())
			mounted = false
		}

	@Test
	fun aScriptWithoutPlayResStaysOnThePicture() =
		runComposeUiTest {
			val renderer = ScriptRenderer(script = null)
			show(renderer)

			awaitBox(renderer, WIDESCREEN_BOX)
			mounted = false
		}

	@Test
	fun theNextItemGetsABoxOfItsOwnShape() =
		runComposeUiTest {
			val renderer = ScriptRenderer(FOUR_BY_THREE)
			show(renderer)
			awaitBox(renderer, WIDESCREEN_BOX)

			backend.size = VideoSize(1080, 1080)
			playNext()

			awaitBox(renderer, IntSize(320, 320))
			mounted = false
		}

	// Until the engine knows the new picture, the new script's own space decides.
	@Test
	fun theNextItemNeverKeepsTheOldSize() =
		runComposeUiTest {
			val renderer = ScriptRenderer(FOUR_BY_THREE)
			show(renderer)
			awaitBox(renderer, WIDESCREEN_BOX)

			backend.size = null
			playNext()
			waitUntil("the renderer forgets the old picture", TIMEOUT_MS) { renderer.storageSize() == null }
			renderer.loadTrack("")

			awaitBox(renderer, IntSize(320, 240))
			mounted = false
		}

	@Test
	fun aPlainCueStaysOnThePicture() =
		runComposeUiTest {
			setContent {
				Box(Modifier.size(PANE.width.dp, PANE.height.dp)) { PlainSubtitleLayer(player) }
			}
			waitForIdle()
			playFirst()
			player.emit(CoreEvents.SubtitleCue, SubtitleCueChange(listOf(SubtitleCue(text = LINE, plainText = LINE))))
			waitForIdle()

			val cue: DpRect = onNodeWithText(LINE).getBoundsInRoot()

			assertTrue(cue.bottom <= PICTURE_BOTTOM, "the cue ends at ${cue.bottom}, the picture at $PICTURE_BOTTOM")
		}

	private fun ComposeUiTest.show(renderer: AssRenderer) {
		setContent {
			if (mounted) {
				Box(Modifier.size(PANE.width.dp, PANE.height.dp)) {
					AssSubtitleLayer(renderer, positionMs = { 0L }, player = player)
				}
			}
		}
		waitForIdle()
		playFirst()
	}

	private fun playFirst() {
		runBlocking {
			player.setup()
			player.queue(listOf(ChromeTestItem(id = "one"), ChromeTestItem(id = "two")))
			player.play()
		}
		player.emit(CoreEvents.FirstFrame, Unit)
	}

	private fun playNext() {
		runBlocking { player.next() }
		player.emit(CoreEvents.FirstFrame, Unit)
	}

	private fun ComposeUiTest.awaitBox(
		renderer: ScriptRenderer,
		box: IntSize,
	) {
		waitUntil("libass draws at $box", TIMEOUT_MS) { renderer.box == box }
	}
}

private class SizedBackend(
	var size: VideoSize?,
) : RecordingVideoBackend() {
	override fun videoSize(): VideoSize? = size
}

// Keeps the storage size by libass-kmp's rule: a host's size wins, zero gives it
// back, and the script's own size counts again from the next track on.
private class ScriptRenderer(
	private val script: AssSize?,
) : AssRenderer by BurstRenderer() {
	@Volatile
	var box: IntSize = IntSize.Zero
		private set

	@Volatile
	private var space: AssSize? = script

	override fun loadTrack(assContent: String) {
		space = script
	}

	override fun storageSize(): AssSize? = space

	override fun storageSize(
		width: Int,
		height: Int,
	) {
		space = AssSize(width, height).takeIf { width > 0 && height > 0 }
	}

	override fun frameSize(
		width: Int,
		height: Int,
	) {
		box = IntSize(width, height)
	}
}

private const val TIMEOUT_MS = 10_000L
private const val LINE = "You should have brought an army."
private val FOUR_BY_THREE = AssSize(640, 480)
private val PANE = IntSize(320, 640)
private val WIDESCREEN_BOX = IntSize(320, 180)

// 320 x 180 in the middle of the pane.
private val PICTURE_BOTTOM = 410.dp
