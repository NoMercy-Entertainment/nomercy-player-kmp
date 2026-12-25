// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PlayerMessageOverlayTest {
	private val width: Dp = 960.dp

	private fun boundsWith(modifier: Modifier): DpRect {
		var bounds = DpRect(0.dp, 0.dp, 0.dp, 0.dp)
		runComposeUiTest {
			setContent {
				Box(Modifier.size(width, 540.dp)) {
					PlayerMessageOverlay(ChromeMessage("Language: Japanese", ChromeMessage.Kind.Host), modifier)
				}
			}
			bounds = onNodeWithTag(MESSAGE_TAG).getBoundsInRoot()
		}
		return bounds
	}

	@Test
	fun aHostLowersAMessageWithoutMovingItSideways() {
		val original: DpRect = boundsWith(Modifier)
		val lowered: DpRect = boundsWith(Modifier.padding(top = 40.dp))

		assertEquals(40f, (lowered.top - original.top).value, 1f, "moves down")
		assertEquals(original.left.value, lowered.left.value, 1f, "keeps its left edge")
		assertEquals(width.value / 2, ((lowered.left + lowered.right) / 2).value, 1f, "stays centered")
	}
}
