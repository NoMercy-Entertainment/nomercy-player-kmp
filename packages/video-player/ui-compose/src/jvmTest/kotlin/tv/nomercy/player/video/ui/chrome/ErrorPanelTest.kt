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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.ScopeKind
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.PluginErrorCodes
import tv.nomercy.player.video.NMVideoPlayer
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a viewer sees when playback fails. */
@OptIn(ExperimentalTestApi::class)
class ErrorPanelTest {
	@Test
	fun aFailureIsShownOnOnePanelOnly() =
		runComposeUiTest {
			val player = NMVideoPlayer(RecordingVideoBackend())
			setContent {
				LaunchedEffect(player) { player.setup(PlayerConfig()) }
				VideoChrome(player, FormFactor.Desktop)
			}
			waitForIdle()

			runOnIdle {
				player.emit(
					CoreEvents.Error,
					PlayerErrorEvent(CoreErrorCodes.LOAD_FAILED, "gone", Severity.ERROR, ErrorScope(ScopeKind.BACKEND)),
				)
			}
			waitForIdle()

			onNodeWithTag(ERROR_TAG).assertExists()
			onNodeWithTag(MESSAGE_TAG).assertDoesNotExist()
		}

	@Test
	fun everyContractCodeHasWordsOfItsOwn() {
		val contract: List<String> = contractCodes()
		assertTrue(contract.size > MINIMUM_CONTRACT_SIZE, "the contract was not read")
		val codes: Set<String> =
			(
				contract +
					listOf(CoreErrorCodes::class.java, PluginErrorCodes::class.java).flatMap(::declaredIn) +
					CODES_NOT_VENDORED_YET
			).toSet()

		val without: List<String> = codes.filterNot(PlaybackErrorMessage::hasWordsFor).sorted()

		assertEquals(emptyList(), without, "${codes.size - without.size} of ${codes.size} codes have words")
	}

	@Test
	fun aCodeWithAFilledInNameIsNeverUnknown() {
		val codes =
			listOf(
				"core:not-implemented/chapters",
				"plugin:skipper/seek-failed",
				"core:lifecycle/audio-failed",
				"plugin:music/service-refused",
			)

		val unknown: List<String> = codes.filter { PlaybackErrorMessage.forError(it, "x") == "Unknown error" }

		assertEquals(emptyList(), unknown)
	}

	@Test
	fun theCodeNamesTheCauseBeforeTheTextDoes() {
		val text = "invalid source, connection closed"

		assertEquals(
			"Your account doesn't have access to this content.",
			PlaybackErrorMessage.forError(CoreErrorCodes.FORBIDDEN, text),
		)
		assertEquals(
			"That content could not be found.",
			PlaybackErrorMessage.forError(CoreErrorCodes.NOT_FOUND, text),
		)
		assertEquals(
			"The connection stopped sending data.",
			PlaybackErrorMessage.forError("core:network/stalled", text),
		)
	}

	// The vendored contract: a code that arrives with a sync fails here until it has words.
	private fun contractCodes(): List<String> {
		val contract: String = File("../contract/contract.json").readText()
		val list: String = contract.substringAfter("\"errors\"").substringAfter('[').substringBefore(']')

		return Regex("\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.toList()
	}

	private fun declaredIn(catalog: Class<*>): List<String> =
		catalog.declaredFields
			.filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
			.onEach { it.isAccessible = true }
			.map { it.get(null) as String }
}

private const val MINIMUM_CONTRACT_SIZE = 80

// Named by the kit's contract/source/codes.ts or by DrmPlugin, not in the vendored copy.
private val CODES_NOT_VENDORED_YET =
	listOf(
		"cast:message/unreadable",
		"core:drm/key-request-failed",
		"core:drm/license-empty",
		"core:drm/license-refused",
		"core:drm/license-request-failed",
		"core:drm/unsupported-scheme",
		"core:media/no-key",
		"core:media/stalled",
		"core:policy/airplayUnavailable",
		"core:policy/audioContextUnsupported",
		"core:policy/audioOutputPickerUnsupported",
		"core:policy/canvas2dUnsupported",
		"core:policy/captureStreamUnsupported",
		"core:policy/castLoadFailed",
		"core:policy/castLoadTimeout",
		"core:policy/castScriptLoadFailed",
		"core:policy/castStartTimeout",
		"core:policy/castUnavailable",
		"core:policy/emeUnsupported",
		"core:policy/fullscreenUnsupported",
		"core:policy/indexedDBUnsupported",
		"core:policy/pausedWhileHidden",
		"core:policy/pipUnsupported",
		"core:policy/remotePlaybackUnavailable",
		"core:policy/setSinkIdUnsupported",
		"core:policy/transferTargetUnknown",
		"core:policy/wakeLockUnsupported",
		"core:state/platform-context-missing",
		"core:stream/no-video-track",
		"libass:engine/out-of-memory",
		"video:subtitles/too-large",
	)
