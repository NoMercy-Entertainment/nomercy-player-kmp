// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.text.intl.Locale
import org.jetbrains.skia.Image
import tv.nomercy.player.core.cues.SpriteCue
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.video.tv.TvChapter
import tv.nomercy.player.video.tv.TvChromeItem
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.TvEpisode
import tv.nomercy.player.video.tv.TvTrack
import tv.nomercy.player.video.ui.chrome.ChromeError
import tv.nomercy.player.video.ui.chrome.ChromeState
import tv.nomercy.player.video.ui.chrome.menus.menuStrings
import tv.nomercy.player.video.ui.chrome.menus.seasonLabel
import tv.nomercy.player.video.ui.thumbnails.PreviewSprite
import tv.nomercy.player.video.ui.thumbnails.SpriteTileSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TvScreensJvmTest {
	private val fixture = ScreenFixture()
	private val controller = fixture.controller
	private val tracks = listOf(TvTrack("first", "English", isCurrent = true), TvTrack("second", "Dutch"))
	private var selected: String? = null
	private val search = TvSearch({}, tracks, { selected = it })
	private var theme by mutableStateOf(TvTheme())
	private val queue =
		listOf(
			TvChromeItem(id = "one", season = 1, episode = 1, durationSeconds = 600.0),
			TvChromeItem(id = "two", season = 2, episode = 1, durationSeconds = 620.0),
		)
	private var feedback by mutableStateOf(ChromeState(queue = queue, queueSize = queue.size, volume = 60))
	private val content =
		fixture.content.copy(
			episodes = listOf(TvEpisode("one", "Arrival"), TvEpisode("two", "The Crossing", isCurrent = true)),
			subtitleTracks = tracks,
		)

	@Test
	fun choosingASeasonMovesFocusToItsFirstEpisode() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mount()
			controller.openDialog(TvDialog.Episodes)
			waitForIdle()
			onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
			val labels = menuStrings(Locale.current.toLanguageTag())
			onNodeWithContentDescription(seasonLabel(labels, 2)).assertIsFocused()
			onRoot().performKeyInput { pressKey(Key.DirectionUp) }
			onRoot().performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			onNodeWithContentDescription(content.episodes.first().title).assertIsFocused()
		}

	@Test
	fun theSettingsSidebarLeavesThePictureAndItsTitleVisible() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mount()
			controller.resume()
			controller.onKey(PlayerKey.Up)
			val title = requireNotNull(content.item?.show)
			val bar = onNodeWithText(title).fetchSemanticsNode().boundsInRoot
			controller.openDialog(TvDialog.Settings)
			waitForIdle()
			val settings = onNodeWithText(title).fetchSemanticsNode().boundsInRoot
			assertEquals(bar.top, settings.top)
			assertEquals(bar.right, settings.right)
			val pixels = onRoot().captureToImage().toPixelMap()
			assertTrue(pixels[350, 360].red > pixels[330, 360].red)
			assertTrue(pixels[1180, 360].red > pixels[1250, 360].red)
		}

	@Test
	fun missingPicturesKeepTheNeighboringTimesInTheStrip() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			controller.dismissPreScreen()
			controller.onKey(PlayerKey.Right)
			setContent { NMTvPlayerView(controller, fixture.transport, content, fixture.strings) }
			val earlier = onNodeWithText("1:50").fetchSemanticsNode().boundsInRoot
			val later = onNodeWithText("2:10").fetchSemanticsNode().boundsInRoot
			assertTrue(earlier.right < later.left)
			capture("seekTimes")
		}

	@Test
	fun everyBuiltInLayerUsesTheSuppliedPalette() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			theme = TvTheme(Color.Red, Color.Blue, Color.Magenta)
			mount(pictures = false)
			checkPalette(TvPart.START)
			controller.resume()
			controller.onKey(PlayerKey.Up)
			checkPalette(TvPart.TOP_BAR)
			controller.onKey(PlayerKey.Right)
			checkPalette(TvPart.SEEK_STRIP)
			controller.cancelSeek()
			controller.showVolume()
			feedback = feedback.copy(message = fixture.strings.buffering)
			checkPalette(TvPart.MESSAGE)
			for (panel in TvDialog.entries.filter { it != TvDialog.None }) {
				controller.openDialog(panel)
				checkPalette(panel.name)
			}
			feedback = feedback.copy(error = ChromeError("PLAYBACK", null))
			checkPalette(TvPart.ERROR)
		}

	private fun ComposeUiTest.checkPalette(name: String) {
		waitForIdle()
		val pixels = onRoot().captureToImage().toPixelMap()
		var strongest = 0f
		for (y in 0 until pixels.height) {
			for (x in 0 until pixels.width) {
				val pixel = pixels[x, y]
				check(pixel.green == 0f) { "$name has a color outside the theme at $x,$y" }
				strongest = maxOf(strongest, pixel.red)
			}
		}
		assertTrue(strongest > 0.8f, name)
	}

	@Test
	fun theThemeRecolorsTextFocusAndBackdropTogether() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mount()
			val before = onRoot().captureToImage().toPixelMap()
			theme = TvTheme(Color.Red, Color.Blue, Color.Green)
			waitForIdle()
			val after = onRoot().captureToImage().toPixelMap()
			assertTrue(after[0, 0].blue > before[0, 0].blue)
			val pixels = (0 until after.height).flatMap { y -> (0 until 300).map { x -> after[x, y] } }
			assertTrue(pixels.any { it.red > 0.9f && it.green < 0.1f })
			assertTrue(pixels.any { it.green > 0.8f && it.red < 0.1f })
			capture("theme")
		}

	@Test
	fun everyPanelHasAFocusedRemoteDestination() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mount()
			capture(TvPart.START, fixture.strings.play)
			controller.resume()
			capture(TvPart.CENTER_OVERLAY)
			controller.onKey(PlayerKey.Up)
			capture(TvPart.TOP_BAR, fixture.strings.play)
			capture(TvPart.BOTTOM_BAR)
			capture(TvPart.CHAPTER_PROGRESS)
			onNodeWithTag(TV_PROGRESS_TAG).assertExists()
			onRoot().performKeyInput { pressKey(Key.DirectionUp) }
			onNodeWithContentDescription(fixture.strings.settings).assertIsFocused()
			onRoot().performKeyInput { pressKey(Key.Enter) }
			capture(TvPart.SETTINGS, fixture.strings.language)
			onRoot().performKeyInput { pressKey(Key.Enter) }
			capture("settingsAudio", tracks.first().label)
			onRoot().performKeyInput { pressKey(Key.Escape) }
			waitForIdle()
			assertEquals(TvDialog.Settings, controller.ui.value.dialog)
			controller.onBack()
			controller.onKey(PlayerKey.Right)
			waitForIdle()
			onNodeWithTag(SEEK_TAG).assertIsFocused()
			capture(TvPart.SEEK_STRIP)
			controller.cancelSeek()
			controller.showVolume()
			capture(TvPart.VOLUME)
			feedback = feedback.copy(message = fixture.strings.buffering)
			capture(TvPart.MESSAGE)
			feedback = feedback.copy(error = ChromeError("PLAYBACK", null))
			capture(TvPart.ERROR, fixture.strings.restart)
			onRoot().performKeyInput { pressKey(Key.DirectionRight) }
			onNodeWithContentDescription(fixture.strings.close).assertIsFocused()
		}

	@Test
	fun trackAndEpisodePanelsFocusTheirCurrentOrFirstChoice() =
		runSkikoComposeUiTest(size = Size(1280f, 720f)) {
			mount()
			controller.openDialog(TvDialog.Episodes)
			capture(TvPart.EPISODES, content.episodes.last().title)
			val episode = onNodeWithContentDescription(content.episodes.last().title).fetchSemanticsNode()
			assertTrue(episode.boundsInRoot.height < TvTheme().episodeImage.value / TvTheme().aspect)
			controller.openDialog(TvDialog.Language)
			capture(TvPart.LANGUAGES)
			controller.openDialog(TvDialog.Subtitle)
			capture(TvPart.SUBTITLES, tracks.first().label)
			onRoot().performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(TvDialog.Subtitle, controller.ui.value.dialog)
			controller.openDialog(TvDialog.SubtitleSearch)
			capture(TvPart.SUBTITLE_SEARCH, tracks.first().label)
			onRoot().performKeyInput { pressKey(Key.DirectionDown) }
			onRoot().performKeyInput { pressKey(Key.Enter) }
			waitForIdle()
			assertEquals(tracks.last().id, selected)
			assertEquals(TvDialog.SubtitleSearch, controller.ui.value.dialog)
			onNodeWithContentDescription(tracks.last().label).assertIsFocused()
			onRoot().performKeyInput { pressKey(Key.Escape) }
			waitForIdle()
			assertEquals(TvDialog.Subtitle, controller.ui.value.dialog)
		}

	private fun ComposeUiTest.mount(pictures: Boolean = true) {
		val sprite = if (pictures) previews() else null
		val background = if (pictures) Color.DarkGray else theme.background
		val state = fixture.transport.copy(chapters = listOf(TvChapter(100.0), TvChapter(320.0)))
		setContent {
			val screens = TvScreens(search = search, feedback = feedback, theme = theme)
			CompositionLocalProvider(LocalTvScreens provides screens) {
				NMTvPlayerView(controller, state, content, fixture.strings, sprite = sprite) {
					Box(Modifier.fillMaxSize().background(background))
				}
			}
		}
		waitForIdle()
	}
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.capture(
	name: String,
	focused: String? = null,
) {
	waitForIdle()
	if (focused != null) onNodeWithContentDescription(focused).assertIsFocused()
	captureFrame(name, Size(1280f, 720f))
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.captureFrame(
	name: String,
	size: Size,
) {
	val bitmap = onRoot().captureToImage().asSkiaBitmap()
	assertEquals(size.width.toInt(), bitmap.width)
	assertEquals(size.height.toInt(), bitmap.height)
	val folder = File(System.getProperty("tv.screens", "build/screenshots/tv"))
	assertTrue(folder.isDirectory || folder.mkdirs())
	Image.makeFromBitmap(bitmap).use { image ->
		requireNotNull(image.encodeToData()).use { data -> File(folder, "$name.png").writeBytes(data.bytes) }
	}
}

private fun previews(): PreviewSprite {
	val directory = File("../ass-subtitles/testdata/moving-ass-s02e11")
	val frames =
		listOf("f0060", "f0061", "f0062").map { name ->
			Image.makeFromEncoded(File(directory, "$name.png").readBytes()).use { it.toComposeImageBitmap() }
		}
	val cues =
		frames.mapIndexed { index, image ->
			val start = index * 100.0
			SpriteCue(start, start + 100.0, "sheet.webp", 0, 0, image.width, image.height)
		}
	return PreviewSprite(
		cues,
		object : SpriteTileSource {
			override fun frame(index: Int): ImageBitmap = frames[index]

			override fun release() = Unit
		},
	)
}
