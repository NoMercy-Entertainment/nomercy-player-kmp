// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the session says about the output before anything plays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class])
class BitPerfectRouteAnswersTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val system: UsbConverterAudioManager = Shadow.extract(context.getSystemService(AudioManager::class.java))
	private val session = BitPerfectSession(context) { throw it }

	@Test
	fun aFileCanBeTakenOnlyAtARateAndChannelCountTheConverterNamesAndWithAWish() {
		assertEquals(true, canTake(rateHz = 96_000, channels = 2))
		assertEquals(true, canTake(rateHz = null, channels = 2))
		assertEquals(false, canTake(rateHz = 44_100, channels = 2))
		assertEquals(false, canTake(rateHz = 96_000, channels = 6))

		session.wish(false)

		assertEquals(false, canTake(rateHz = 96_000, channels = 2))
	}

	private fun canTake(
		rateHz: Int?,
		channels: Int,
	): Boolean = session.takes { format -> format.holds(channels, rateHz) }
}
