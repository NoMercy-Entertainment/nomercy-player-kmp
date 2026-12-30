// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.tv

import androidx.compose.ui.input.key.KeyEvent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import android.view.KeyEvent as AndroidKeyEvent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [SDK_UNDER_TEST])
class ActivationAndroidTest {
	private val selected = mutableListOf<String>()

	@Test
	fun aKeyHeldWhileTheMenuOpensDoesNotChooseItsFirstRow() {
		Activation().press("subtitles", repeat = 0)
		val firstRow = Activation()
		firstRow.press("off", repeat = 1)
		firstRow.press("off", repeat = 2)
		firstRow.release()
		assertEquals(listOf("subtitles"), selected)
	}

	@Test
	fun theNextPressAfterAHeldKeyChoosesTheRow() {
		val row = Activation()
		row.press("off", repeat = 1)
		row.release()
		row.press("off", repeat = 0)
		assertEquals(listOf("off"), selected)
	}

	private fun Activation.press(
		row: String,
		repeat: Int,
	) = handle(select(AndroidKeyEvent.ACTION_DOWN, repeat)) { selected += row }

	private fun Activation.release() = handle(select(AndroidKeyEvent.ACTION_UP, repeat = 0)) { selected += "release" }

	private fun select(
		action: Int,
		repeat: Int,
	) = KeyEvent(AndroidKeyEvent(0L, 0L, action, AndroidKeyEvent.KEYCODE_DPAD_CENTER, repeat))
}

private const val SDK_UNDER_TEST = 34
