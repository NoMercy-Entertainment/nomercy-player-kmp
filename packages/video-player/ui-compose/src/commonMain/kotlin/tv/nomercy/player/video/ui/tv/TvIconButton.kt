// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role

@Composable
internal fun TvIconButton(
	icon: ImageVector,
	description: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val theme = tvTheme
	var focused by remember { mutableStateOf(false) }
	val handle = menuKeys(focused, onClick)
	val border = if (focused) Modifier.border(theme.outline, theme.focus, CircleShape) else Modifier
	Box(
		modifier =
			modifier
				.size(theme.button)
				.then(border)
				.onFocusChanged { focused = it.isFocused }
				.onPreviewKeyEvent(handle)
				.clickable(role = Role.Button, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Image(icon, description, Modifier.size(theme.icon), colorFilter = ColorFilter.tint(theme.foreground))
	}
}
