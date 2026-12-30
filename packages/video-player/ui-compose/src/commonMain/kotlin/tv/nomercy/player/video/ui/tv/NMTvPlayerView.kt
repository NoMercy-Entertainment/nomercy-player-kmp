// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.video.tv.TvChromeContent
import tv.nomercy.player.video.tv.TvChromeController
import tv.nomercy.player.video.tv.TvChromeUi
import tv.nomercy.player.video.tv.TvDialog
import tv.nomercy.player.video.tv.TvTransportState
import tv.nomercy.player.video.ui.chrome.ChromeState
import tv.nomercy.player.video.ui.chrome.PluginOverlayContributions
import tv.nomercy.player.video.ui.thumbnails.PreviewSprite

@Composable
public fun NMTvPlayerView(
	controller: TvChromeController,
	transport: TvTransportState,
	content: TvChromeContent,
	strings: TvChromeStrings,
	modifier: Modifier = Modifier,
	sprite: PreviewSprite? = null,
	player: ComposedPlayer? = null,
	onUnhandledKey: (PlayerKey) -> Boolean = { false },
	surface: @Composable () -> Unit = {},
) {
	TvPlayerFrame(TvScene(controller, transport, content, strings, sprite, player), modifier, onUnhandledKey, surface)
}

@Composable
internal fun TvPlayerFrame(
	scene: TvScene,
	modifier: Modifier = Modifier,
	onUnhandledKey: (PlayerKey) -> Boolean = { false },
	surface: @Composable () -> Unit = {},
	over: @Composable () -> Unit = {},
) {
	val controller: TvChromeController = scene.controller
	val ui: TvChromeUi by controller.ui.collectAsState()
	val screens = LocalTvScreens.current
	val root: FocusRequester = remember { FocusRequester() }
	val activation = remember(controller) { Activation() }

	var rootHasFocus: Boolean by remember { mutableStateOf(false) }

	val recovery = remember(root) { TvRecovery(root) }
	TvFocusWatchdog(recovery) { rootHasFocus }

	Box(
		modifier =
			modifier
				.fillMaxSize()
				.testTag(ROOT_TAG)
				.focusRequester(root)
				.onFocusChanged {
					rootHasFocus = it.hasFocus
					if (!it.hasFocus) activation.reset()
				}.onPreviewKeyEvent(activation::consumeRepeat)
				.onKeyEvent { event ->
					val key = playerKeyOf(event)
					key != null && (scene.handle(key, screens) || onUnhandledKey(key))
				}.focusable(),
	) {
		TvPicture(scene, ui, surface) {
			CompositionLocalProvider(LocalTvRecovery provides recovery) { TvChromeLayers(ui, scene) }
			over()
		}
	}
}

internal val LocalTvScene = compositionLocalOf<TvScene?> { null }

internal data class TvScene(
	val controller: TvChromeController,
	val transport: TvTransportState,
	val content: TvChromeContent,
	val strings: TvChromeStrings,
	val sprite: PreviewSprite?,
	val player: ComposedPlayer?,
) {
	fun handle(
		key: PlayerKey,
		screens: TvScreens,
	): Boolean {
		val state = controller.ui.value
		val horizontal = key == PlayerKey.Left || key == PlayerKey.Right
		val canSeek = TvPart.SEEK_STRIP in screens.order && transport.durationSeconds > 0
		if (horizontal && !canSeek) return false
		if (key == PlayerKey.Back && screens.exitsDirectly(state)) {
			controller.callbacks.exitPlayer()
			return true
		}
		return controller.onKey(key)
	}
}

private fun TvScreens.exitsDirectly(ui: TvChromeUi): Boolean {
	val watching = ui.dialog == TvDialog.None && !ui.controlsVisible
	return watching && TvPart.START !in order
}

@Composable
private fun TvChromeLayers(
	ui: TvChromeUi,
	scene: TvScene,
) {
	val screens = LocalTvScreens.current
	val feedback = screens.feedback?.waitFeedback(ui, scene.strings) ?: playerFeedback(scene, ui)
	val commands = tvCommands(scene)
	LaunchedEffect(ui, screens, scene.content) {
		if (ui.preScreenVisible && TvPart.START !in screens.order) scene.controller.dismissPreScreen()
		if (ui.seekMode && TvPart.SEEK_STRIP !in screens.order) scene.controller.cancelSeek()
		val dialog = ui.dialog.part()
		if (dialog != null && !screens.available(dialog, scene.content, scene.controller.hasSearch)) {
			scene.controller.onBack()
		}
	}
	CompositionLocalProvider(
		LocalTvScene provides scene,
		LocalTvFeedback provides feedback,
		LocalTvCommands provides commands,
		LocalTvSkip provides rememberTvSkip(scene, feedback, ui),
	) {
		for (name in screens.order) {
			key(name) {
				TvTransition(name, screens.visible(name, ui, feedback)) {
					TvSlot(name) { modifier -> TvLayer(name, scene, ui, modifier) }
				}
			}
		}
	}
}

private fun TvDialog.part(): String? =
	when (this) {
		TvDialog.None -> null
		TvDialog.PreScreen -> TvPart.START
		TvDialog.Episodes -> TvPart.EPISODES
		TvDialog.Language -> TvPart.LANGUAGES
		TvDialog.Subtitle -> TvPart.SUBTITLES
		TvDialog.SubtitleSearch -> TvPart.SUBTITLE_SEARCH
		TvDialog.Settings -> TvPart.SETTINGS
	}

private fun TvScreens.visible(
	name: String,
	ui: TvChromeUi,
	feedback: ChromeState,
): Boolean {
	val watching = ui.dialog == TvDialog.None && !ui.preScreenVisible
	val controls = watching && ui.controlsVisible
	val strip = watching && ui.seekMode
	val transport = controls || strip
	return when (name) {
		TvPart.TOP_BAR -> controls && !strip
		TvPart.BOTTOM_BAR -> transport
		TvPart.CHAPTER_PROGRESS -> detachedProgress(transport)
		TvPart.SEEK_STRIP -> strip
		TvPart.START -> ui.preScreenVisible || ui.dialog == TvDialog.PreScreen
		TvPart.VOLUME -> ui.volumeIndicatorVisible
		TvPart.MESSAGE -> !feedback.message.isNullOrBlank() && feedback.error == null
		TvPart.ERROR -> feedback.error != null
		TvPart.CENTER_OVERLAY -> true
		else -> isPanel(name, ui)
	}
}

private fun TvScreens.detachedProgress(show: Boolean): Boolean {
	val detached = TvPart.BOTTOM_BAR !in order || TvPart.BOTTOM_BAR in parts
	return show && detached
}

private fun isPanel(
	name: String,
	ui: TvChromeUi,
): Boolean = name !in TvPart.defaults || name == ui.dialog.part()

@Composable
private fun TvLayer(
	name: String,
	scene: TvScene,
	ui: TvChromeUi,
	modifier: Modifier,
) {
	val controller = scene.controller
	val safe = modifier.tvSafeArea()
	when (name) {
		TvPart.TOP_BAR ->
			TvTopBar(scene.content.item, scene.strings, controller::openDialog, safe, controller::setTopBarFocus)
		TvPart.BOTTOM_BAR -> BottomLayer(scene, ui.seekMode, safe)
		TvPart.CHAPTER_PROGRESS -> DetachedProgress(scene.transport, safe)
		TvPart.SEEK_STRIP -> SeekLayer(scene, safe)
		TvPart.CENTER_OVERLAY -> {
			Box(modifier.fillMaxSize(), Alignment.Center) { PluginOverlayContributions(scene.player) }
			TvSkipLayer(safe)
		}
		TvPart.START ->
			TvPreScreen(
				scene.content,
				scene.strings,
				TvPreScreenActions(controller::resume, controller::restart, controller::openDialog),
				safe,
			)
		TvPart.VOLUME -> VolumeLayer(scene.strings, safe)
		TvPart.MESSAGE -> MessageLayer(safe)
		TvPart.ERROR -> ErrorLayer(scene, safe)
		else -> TvPanel(name, scene, safe)
	}
}

@Composable
private fun BottomLayer(
	scene: TvScene,
	seeking: Boolean,
	modifier: Modifier,
) {
	val play = remember { FocusRequester() }
	LaunchedEffect(seeking) {
		if (!seeking) play.requestFocus()
	}
	Box(modifier.fillMaxWidth(), Alignment.BottomCenter) {
		TvBottomBar(scene.transport, scene.controller.callbacks, scene.strings, playFocusRequester = play)
	}
}

@Composable
private fun SeekLayer(
	scene: TvScene,
	modifier: Modifier,
) {
	Box(modifier.fillMaxWidth().padding(bottom = tvTheme.seekInset), Alignment.BottomCenter) {
		TvSeekContainer(
			state = scene.transport,
			callbacks = scene.controller.callbacks,
			onCommit = scene.controller::commitSeek,
			onCancel = { scene.controller.cancelSeek() },
			sprite = scene.sprite,
			strings = scene.strings,
		)
	}
}

internal const val ROOT_TAG = "nm-tv-root"
