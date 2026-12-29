// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.ScopeKind
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.i18n.errorText
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.NMVideoPlayerView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** What a viewer sees when playback fails. */
@OptIn(ExperimentalTestApi::class)
class ErrorPanelTest {
	@Test
	fun aFailureIsShownOnOnePanelOnly() = verifyPanel(FormFactor.Desktop)

	@Test
	fun theTelevisionShowsTheSamePanel() = verifyPanel(FormFactor.Tv)

	@Test
	fun thePhoneShowsTheSamePanel() = verifyPanel(FormFactor.Phone)

	@Test
	fun theTabletShowsTheSamePanel() = verifyPanel(FormFactor.Tablet)

	private fun verifyPanel(formFactor: FormFactor) =
		runComposeUiTest {
			val player = NMVideoPlayer(RecordingVideoBackend())
			setContent {
				LaunchedEffect(player) { player.setup(PlayerConfig(language = "nl")) }
				NMVideoPlayerView(player, capabilities = ChromeCapabilities(formFactor))
			}
			waitForIdle()

			runOnIdle {
				val scope = ErrorScope(ScopeKind.BACKEND)
				val code = CoreErrorCodes.NOT_FOUND
				val event = PlayerErrorEvent(code, "gone", Severity.ERROR, scope)
				when (formFactor) {
					FormFactor.Phone -> player.emit(CoreEvents.Fatal, event.copy(severity = Severity.FATAL))
					FormFactor.Tablet -> {
						val error = PlayerError(code, scope, message = event.message)
						player.emit(CoreEvents.ItemFailed, ItemFailed(ChromeTestItem(), error))
					}
					FormFactor.Desktop, FormFactor.Tv -> player.emit(CoreEvents.Error, event)
				}
			}
			waitForIdle()

			onNodeWithTag(ERROR_TAG).assertExists()
			onNodeWithText("Dit bestand staat nu niet op de server.").assertExists()
			onNodeWithTag(ERROR_CODE_TAG).assertTextEquals(CoreErrorCodes.NOT_FOUND)
			onNodeWithText("gone").assertDoesNotExist()
			onNodeWithTag(MESSAGE_TAG).assertDoesNotExist()
		}

	@Test
	fun legacyEntryPointStillWorksInTheDeviceLanguage() {
		val legacy = Class.forName("tv.nomercy.player.video.ui.chrome.PlaybackErrorMessage")
		val method = legacy.getMethod("forError", String::class.java, String::class.java)
		val instance = legacy.getField("INSTANCE").get(null)
		val codes =
			listOf(
				CoreErrorCodes.NOT_FOUND,
				"core:not-implemented/chapters",
				"plugin:skipper/seek-failed",
				"core:lifecycle/audio-failed",
				"plugin:music/service-refused",
				null,
			)
		for (code in codes) {
			val sentence = method.invoke(instance, code, "Network timeout")
			assertEquals(errorText(code), sentence)
			assertNotEquals("Unknown error", sentence)
		}
	}
}
