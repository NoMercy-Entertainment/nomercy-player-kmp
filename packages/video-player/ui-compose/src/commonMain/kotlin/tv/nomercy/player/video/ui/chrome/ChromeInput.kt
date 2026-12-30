// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import tv.nomercy.player.core.input.KeyCombo
import tv.nomercy.player.core.input.KeyHandlerScope
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.input.VideoKeyHandlerPlugin

/**
 * Whether the keyboard reference is up, and how to change that.
 *
 * One value because two things need it: the key handler, which opens and closes it,
 * and the layer that draws it. Passed as a pair of arguments it pushed both the
 * assembly and the input builder past their limits, and it is one piece of state.
 */
public class ShortcutsPanel(
	public val open: Boolean,
	public val onToggle: () -> Unit,
	public val onDismiss: () -> Unit,
)

/** Provide false to keep playback running while keyboard help is open. */
public val LocalPauseOnShortcuts: ProvidableCompositionLocal<Boolean> = compositionLocalOf { true }

@Composable
internal fun rememberShortcutsPanel(
	player: NMVideoPlayer,
	commands: ChromeCommands,
): ShortcutsPanel {
	val pause = LocalPauseOnShortcuts.current
	var open by remember(player) { mutableStateOf(false) }
	var resumeItem by remember(player) { mutableStateOf<String?>(null) }

	fun dismiss() {
		open = false
		val item = resumeItem ?: return
		resumeItem = null
		if (player.item()?.id == item && player.playState() == PlayState.PAUSED) commands.setPlaying(true)
	}

	fun toggle() {
		if (open) return dismiss()
		open = true
		if (pause && player.playState() == PlayState.PLAYING) {
			resumeItem = player.item()?.id
			commands.setPlaying(false)
		}
	}
	return ShortcutsPanel(open, ::toggle, ::dismiss)
}

/**
 * What the tap zones need, which is nothing the rest of this class uses.
 *
 * One value because it travels as one: the zones toggle rather than set —
 * playback, fullscreen, volume — so they read the state, write through the
 * commands, and stamp the seek run off the same clock.
 */
internal class TouchZoneInput(
	val state: ChromeState,
	val commands: ChromeCommands,
	val nowMs: () -> Long,
)

internal val LocalChromeFocus = compositionLocalOf<ChromeFocus?> { null }

internal class ChromeFocus {
	val requester = FocusRequester()
	var active = false
}

internal class ChromeInput(
	val keys: VideoKeyHandlerPlugin?,
	val controller: ChromeController,
	val zones: TouchZoneInput,
	val gestures: ChromeGestures?,
	val panel: ShortcutsPanel,
	/**
	 * The key handler's focus target, remembered by the caller.
	 *
	 * Held here rather than created here because a FocusRequester built during
	 * composition is a NEW one every recomposition, and requesting focus on one
	 * that was never attached to a node does nothing at all — which would make
	 * this fix look applied and change nothing.
	 */
	val focus: ChromeFocus,
) {
	val pointerDriven: Boolean get() = keys != null

	// The node the key handler listens through, and the thing that keeps it
	// focused.
	//
	// Compose Desktop clears focus when a press lands on something that is not
	// itself focusable, so every chrome button was silently switching the
	// keyboard off: the shortcuts worked until the viewer clicked once, and
	// then nothing did. Re-requesting on every press puts the target back
	// before the key arrives.

	fun pointerModifier(): Modifier =
		if (!pointerDriven) {
			Modifier
		} else {
			Modifier
				.onFocusChanged { focus.active = it.hasFocus }
				.focusRequester(focus.requester)
				.focusable()
				.pointerActivity(
					onMove = controller::bumpActivity,
					onExit = controller::onPointerExit,
					onPress = { focus.requester.requestFocus() },
				)
		}

	// The chrome wakes on any press it recognises and then the key does whatever
	// it is bound to. A press neither of them wants stays with the platform,
	// which is what leaves the window's own shortcuts working.
	fun keyModifier(): Modifier {
		val handler: VideoKeyHandlerPlugin = keys ?: return Modifier

		// Kept under BOTH scopes, and it does not double-handle.
		//
		// The window hook consumes what it acts on — AWT stops dispatching a
		// press the moment a dispatcher claims it — so this only ever sees what
		// the window route declined. Gating it off under Window scope instead
		// was the first form and it left the chrome deaf wherever no global hook
		// exists: on Android, and in every Compose test, where the shipped
		// shortcut test went from passing to failing without the shipped
		// behaviour changing at all.
		return Modifier.onKeyEvent { event -> handlePress(handler, keyComboOf(event)) }
	}

	/**
	 * Presses from the whole window, for the scope the reference defaults to.
	 *
	 * Composed rather than returned as a modifier because there is no node to
	 * hang it on: that is the point of the scope. A press nobody has bound is
	 * refused, so the window's own shortcuts still work.
	 */
	@Composable
	fun WindowKeys() {
		val handler: VideoKeyHandlerPlugin = keys ?: return

		val window = handler.scope == KeyHandlerScope.Window
		LaunchedEffect(focus, window, panel.open) {
			if (window && !panel.open) focus.requester.requestFocus()
		}
		WindowKeyEvents(enabled = window) { combo -> handlePress(handler, combo) }
	}

	private fun handlePress(
		handler: VideoKeyHandlerPlugin,
		combo: KeyCombo?,
	): Boolean {
		if (combo == null || !handler.enabled()) return false

		controller.bumpActivity()

		// Before the handler, because the handler would answer Escape by leaving
		// fullscreen while a panel is open over the picture.
		if (isShortcutsKey(combo)) {
			panel.onToggle()
			return true
		}

		return !panel.open && handler.handle(combo)
	}

	private fun isShortcutsKey(combo: KeyCombo): Boolean = isShortcutsCombo(combo, panel.open)
}

/**
 * The keyboard reference, with its own strings, drawn only when it is open.
 *
 * Gating inside rather than at the call site keeps the assembly one line shorter and
 * puts the condition next to the thing it conditions.
 */
@Composable
internal fun ShortcutsLayer(
	panel: ShortcutsPanel,
	seekStep: Double,
	handler: VideoKeyHandlerPlugin?,
) {
	if (!panel.open || handler == null) return

	val locale: String = rememberChromeLocale()

	ShortcutsOverlay(
		title = ChromeTranslations.get(locale, "plugin.desktop-ui.shortcuts.title"),
		groups = shortcutGroups(locale, seekStep).boundTo(handler.bindings().keys),
		hint = ChromeTranslations.get(locale, "plugin.desktop-ui.shortcuts.hint"),
		onDismiss = panel.onDismiss,
	)
}

/**
 * Whether a press means "show me the shortcuts" or "close them".
 *
 * Its own function so it can be driven without a window. Every part of this that
 * could be wrong is a STRING — keyComboOf builds a canonical like `shift+?` out of
 * the event's code point, and a predicate that matched `slash` or `question` instead
 * would compile, read correctly, and never fire. That is not something the render
 * proves either: the overlay simply never appears and looks unimplemented.
 */
internal fun isShortcutsCombo(
	combo: KeyCombo,
	open: Boolean,
): Boolean =
	when (combo.canonical.lowercase()) {
		// `?` on a layout that has its own key for it, and Shift-and-slash on the
		// layouts that do not. Both are the web's `shortcuts.help`.
		"?", "shift+?", "shift+/" -> true
		// Only while it is up, so the same press leaves fullscreen otherwise.
		//
		// Two spellings for one key. `keyComboOf` asks `playerKeyOf` first, and
		// that maps a keyboard's Escape and a remote's back button to the same
		// [PlayerKey.Back] — so what actually arrives is "Back". Matching the
		// web's own spelling alone compiled, read correctly, and closed nothing.
		BACK, ESCAPE -> open
		else -> false
	}

private val BACK: String = PlayerKey.Back.combo.lowercase()

// The name a platform that does not route through playerKeyOf would produce.
private const val ESCAPE = "escape"
