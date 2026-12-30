// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import tv.nomercy.player.ui.FluentIcons

@Composable
public fun TvMenuItem(
	label: String,
	onSelect: () -> Unit,
	modifier: Modifier = Modifier,
	detail: String? = null,
	isCurrent: Boolean = false,
	focusRequester: FocusRequester? = null,
) {
	val row = TvRowLabel(label, detail, isCurrent)
	val target = focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier
	TvChoice(row, onSelect, modifier.then(target))
}

internal class TvRowLabel(
	val label: String,
	val detail: String? = null,
	val isCurrent: Boolean = false,
	val setting: TvSetting? = null,
)

@Composable
internal fun TvChoice(
	row: TvRowLabel,
	onSelect: () -> Unit,
	modifier: Modifier = Modifier,
	leading: (@Composable () -> Unit)? = null,
) {
	val theme = tvTheme
	var focused by remember { mutableStateOf(false) }
	val handle = menuKeys(focused, onSelect)
	val sidebar = row.setting != null
	val interaction =
		if (row.setting?.enabled == false) {
			Modifier.alpha(theme.disabledAlpha).semantics { disabled() }
		} else {
			Modifier.onPreviewKeyEvent(handle).clickable(onClick = onSelect)
		}
	Row(
		modifier =
			modifier
				.fillMaxWidth()
				.choiceBackground(row, focused)
				.onFocusChanged { focused = it.isFocused }
				.semantics {
					contentDescription = row.label
					selected = row.isCurrent
				}.then(interaction)
				.heightIn(min = theme.row)
				.padding(horizontal = theme.medium, vertical = if (sidebar) theme.rowPadding else theme.small),
		verticalAlignment = Alignment.CenterVertically,
	) {
		leading?.invoke()
		ChoiceLabel(row, Modifier.weight(1f))
		if (row.isCurrent) {
			val tint = ColorFilter.tint(theme.foreground)
			Image(FluentIcons.Checkmark, null, Modifier.size(theme.icon), colorFilter = tint)
		}
	}
}

@Composable
private fun Modifier.choiceBackground(
	row: TvRowLabel,
	focused: Boolean,
): Modifier {
	val theme = tvTheme
	val sidebar = row.setting != null
	val shape = RoundedCornerShape(if (sidebar) theme.small else theme.medium)
	val width = if (sidebar) theme.outline else theme.border
	val outline = if (focused) border(width, theme.outlineColor, shape) else this
	val fill =
		when {
			row.isCurrent -> theme.selection
			focused -> theme.highlight
			else -> theme.clear
		}
	return outline.background(fill, shape)
}

@Composable
private fun ChoiceLabel(
	row: TvRowLabel,
	modifier: Modifier,
) {
	Column(modifier) {
		val style = if (row.setting == null) tvTheme.label else tvTheme.sidebarLabel
		BasicText(row.label, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
		row.detail?.let { BasicText(it, style = tvTheme.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis) }
	}
}

@Composable
internal fun menuKeys(
	focused: Boolean,
	select: () -> Unit,
): (KeyEvent) -> Boolean {
	val focus = LocalFocusManager.current
	val activation = remember(focused) { Activation() }
	return { event ->
		val direction =
			when (event.key) {
				Key.DirectionUp -> FocusDirection.Up
				Key.DirectionDown -> FocusDirection.Down
				Key.DirectionLeft -> FocusDirection.Left
				Key.DirectionRight -> FocusDirection.Right
				else -> null
			}
		if (direction != null && event.type == KeyEventType.KeyDown) {
			focus.moveFocus(direction)
		} else {
			activation.handle(event, select)
		}
	}
}
