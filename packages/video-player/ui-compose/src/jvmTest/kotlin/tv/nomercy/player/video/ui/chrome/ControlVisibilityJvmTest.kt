// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.ScopeKind
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.i18n.errorText
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.NMVideoPlayerView
import tv.nomercy.player.video.ui.chrome.menus.LABEL_TAG_SUFFIX
import tv.nomercy.player.video.ui.chrome.menus.ROW_SPEED
import tv.nomercy.player.video.ui.chrome.menus.ROW_SPEED_VALUE
import tv.nomercy.player.video.ui.chrome.menus.menuStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class ControlVisibilityJvmTest : ChromeControlsScene() {
	// controls-1/error-and-speed-parity
	@Test
	fun theErrorNamesAndSixSpeedRowsMatchTheWebPlayer() =
		runComposeUiTest {
			assertEquals("core:stream/media-absent", CoreErrorCodes.MEDIA_ABSENT)
			assertEquals("core:media/decode-skip", CoreErrorCodes.DECODE_SKIP)
			assertEquals("core:network/not-found", CoreErrorCodes.NOT_FOUND)
			mount()
			settle()
			pressSettings()
			onNodeWithTag(ROW_SPEED).performClick()
			settle()
			val locale = androidx.compose.ui.text.intl.Locale.current
			val normal = menuStrings(locale.toLanguageTag()).normalSpeed
			val labels = listOf("0.5×", "0.75×", normal, "1.25×", "1.5×", "2×")
			val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
			for ((speed, label) in speeds.zip(labels)) {
				val tag = "$ROW_SPEED_VALUE$speed$LABEL_TAG_SUFFIX"
				onNodeWithTag(tag, useUnmergedTree = true).assertTextEquals(label)
			}
			onNodeWithTag("${ROW_SPEED_VALUE}0.25").assertDoesNotExist()
			onNodeWithTag("${ROW_SPEED_VALUE}1.75").assertDoesNotExist()
		}

	// controls-2/error-text-raw-or-english
	@Test
	fun everyPlaybackFailureShowsADutchSentenceInsteadOfEngineText() =
		runComposeUiTest {
			val player = NMVideoPlayer(backend)
			setContent {
				LaunchedEffect(player) { player.setup(PlayerConfig(language = "nl")) }
				NMVideoPlayerView(player, capabilities = ChromeCapabilities(FormFactor.Desktop))
			}
			waitForIdle()
			val scope = ErrorScope(ScopeKind.BACKEND)
			val detail = "Network timeout"
			for (code in CoreErrorCodes.all + backendErrors) {
				val event = PlayerErrorEvent(code, detail, Severity.ERROR, scope)
				runOnIdle { player.emit(CoreEvents.Error, event) }
				waitForIdle()
				val sentence = errorText(code, "nl")
				assertNotEquals(errorText(code, "en"), sentence, code)
				assertTrue(sentence.endsWith(".") && "{" !in sentence, code)
				onNodeWithTag(ERROR_CODE_TAG).assertTextEquals(code)
				onNodeWithText(sentence).assertExists()
				onNodeWithText(detail).assertDoesNotExist()
			}
		}

	private val backendErrors =
		listOf(
			"ERROR_CODE_IO_UNSPECIFIED",
			"ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
			"ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT",
			"ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE",
			"ERROR_CODE_IO_BAD_HTTP_STATUS",
			"ERROR_CODE_IO_FILE_NOT_FOUND",
			"ERROR_CODE_PARSING_CONTAINER_MALFORMED",
			"ERROR_CODE_PARSING_MANIFEST_MALFORMED",
			"ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED",
			"ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED",
			"ERROR_CODE_DECODER_INIT_FAILED",
			"ERROR_CODE_DECODER_QUERY_FAILED",
			"ERROR_CODE_DECODING_FAILED",
			"ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES",
			"ERROR_CODE_DECODING_FORMAT_UNSUPPORTED",
			"ERROR_CODE_AUDIO_TRACK_INIT_FAILED",
			"ERROR_CODE_AUDIO_TRACK_WRITE_FAILED",
			"ERROR_CODE_DRM_UNSPECIFIED",
			"ERROR_CODE_DRM_SCHEME_UNSUPPORTED",
			"ERROR_CODE_DRM_PROVISIONING_FAILED",
			"ERROR_CODE_DRM_CONTENT_ERROR",
			"ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED",
		)

	private val first = ChromeTestItem("first", "First poster", "https://example.com/first.mp4")
	private val second = ChromeTestItem("second", "Second poster", "https://example.com/second.mp4")
	private val switch = mutableStateOf(false)
	private val loading = CompletableDeferred<Unit>()
	private val resume = CompletableDeferred<Unit>()

	private fun ComposeUiTest.openTouchPlayer() {
		val engine =
			object : RecordingVideoBackend() {
				override suspend fun load(
					url: String,
					opts: LoadOptions,
				) {
					if (url == second.url) {
						loading.complete(Unit)
						resume.await()
					}
					super.load(url, opts)
				}
			}
		val player = NMVideoPlayer(engine)
		val slots =
			ChromeSlots(backdrop = { state, _ ->
				val title = state.item?.title.orEmpty()
				BasicText(title, Modifier.testTag(title))
			})
		setContent {
			LaunchedEffect(switch.value) {
				if (switch.value) {
					player.item(second.id, autoplay = true)
				} else {
					player.setup()
					player.queue(listOf(first, second))
					player.play()
				}
			}
			VideoChrome(player, FormFactor.Phone, slots = slots, inactivityMs = 4_000L)
		}
		waitForIdle()
		mainClock.autoAdvance = false
	}

	// controls-1/focus-does-not-pin-controls
	@Test
	fun focusedControlsFadeAfterFourSecondsAndTheOldPosterClearsDuringTheSwitch() =
		runComposeUiTest {
			openTouchPlayer()
			mainClock.advanceTimeBy(4_500L)
			onNodeWithTag(TRANSPORT_BAR_TAG).assertDoesNotExist()
			onNodeWithTag(TOUCH_ZONES_TAG).performTouchInput { click(percentOffset(0.2f, 0.5f)) }
			settle()
			onNodeWithTag(FULLSCREEN_TAG).requestFocus()
			mainClock.advanceTimeBy(3_300L)
			onNodeWithTag(TRANSPORT_BAR_TAG).assertExists()
			// Allow the exit animation to finish after the four-second timer.
			mainClock.advanceTimeBy(700L)
			waitForIdle()
			onNodeWithTag(TRANSPORT_BAR_TAG).assertDoesNotExist()
			onNodeWithTag(first.title).assertExists()
			runOnIdle { switch.value = true }
			settle()
			assertTrue(loading.isCompleted)
			onNodeWithTag(first.title).assertDoesNotExist()
			runOnIdle { resume.complete(Unit) }
			settle()
			onNodeWithTag(second.title).assertExists()
		}
}
