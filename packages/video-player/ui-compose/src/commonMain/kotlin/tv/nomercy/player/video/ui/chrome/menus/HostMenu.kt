// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome.menus

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.VideoUiOptions

public class SettingsToggleItem(
	public val id: String,
	public val label: () -> String,
	public val get: () -> Boolean,
	public val set: (Boolean) -> Unit,
) {
	internal fun toggle() {
		set(!get())
	}
}

public class SubtitleMenuAction(
	public val id: String,
	public val label: () -> String,
	public val icon: ImageVector? = null,
	public val onSelect: (NMVideoPlayer) -> Unit,
)

internal class HostMenu(
	private val player: NMVideoPlayer,
	val options: VideoUiOptions,
) {
	fun actions(pane: MenuState): List<SubtitleMenuAction> =
		when (pane) {
			MenuState.Main -> options.settingsMenuActions
			MenuState.Subtitle -> options.subtitleMenuActions
			else -> emptyList()
		}

	fun select(action: SubtitleMenuAction) {
		action.onSelect(player)
	}

	fun imageUrl(path: String): String {
		if (':' in path.substringBefore('/') || path.startsWith("//")) return path
		val base = options.imageBaseUrl ?: player.options().baseImageUrl.orEmpty()
		return base + path
	}
}

internal val LocalHostMenu = compositionLocalOf<HostMenu?> { null }

@Composable
internal fun HostRows(
	pane: MenuState,
	onMenuChange: (MenuState) -> Unit,
) {
	val host = LocalHostMenu.current ?: return
	if (pane == MenuState.Main) {
		host.options.settingsItems.forEach { item -> ToggleRow(item) }
	}
	host.actions(pane).forEach { action ->
		MenuRow(action.label(), tag = action.id, icon = action.icon) {
			host.select(action)
			onMenuChange(MenuState.Hidden)
		}
	}
}

@Composable
private fun ToggleRow(item: SettingsToggleItem) {
	var checked by remember(item, item.get()) { mutableStateOf(item.get()) }
	MenuRow(item.label(), tag = item.id, isCurrent = checked) {
		item.toggle()
		checked = item.get()
	}
}
