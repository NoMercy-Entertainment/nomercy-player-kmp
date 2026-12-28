// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.flow.MutableStateFlow
import tv.nomercy.player.core.device.BitPerfectReason
import tv.nomercy.player.core.device.BitPerfectState
import kotlin.test.Test
import kotlin.test.assertEquals

/** An engine at an output that takes sound without mixing. */
private class UnmixedBackend : SilentBackend() {
	override val bitPerfectState = MutableStateFlow(BitPerfectState(isWished = true, BitPerfectReason.ACTIVE))

	override fun bitPerfect(wished: Boolean) {
		bitPerfectState.value =
			BitPerfectState(wished, if (wished) BitPerfectReason.ACTIVE else BitPerfectReason.TURNED_OFF)
	}
}

class BitPerfectMusicTest {
	@Test
	fun theWishReachesTheEngineAndItsAnswerComesBack() {
		val player = NMMusicPlayer(UnmixedBackend())
		assertEquals(BitPerfectState(isWished = true, BitPerfectReason.ACTIVE), player.bitPerfectState.value)

		player.bitPerfect(wished = false)
		assertEquals(BitPerfectState(isWished = false, BitPerfectReason.TURNED_OFF), player.bitPerfectState.value)
	}

	@Test
	fun aWishMadeDuringACastIsForTheEngineOfThisDevice() {
		val player = NMMusicPlayer(UnmixedBackend())
		val endCast: () -> Unit = player.wrapBackend { SilentBackend() }
		player.bitPerfect(wished = false)
		endCast()

		assertEquals(BitPerfectReason.TURNED_OFF, player.bitPerfectState.value.reason)
	}

	@Test
	fun anEngineThatOnlyMixesSaysSo() {
		listOf(NMMusicPlayer(SilentBackend()), NMMusicPlayer()).forEach { player ->
			player.bitPerfect(wished = true)
			assertEquals(BitPerfectReason.PLATFORM_CANNOT, player.bitPerfectState.value.reason)
		}
	}
}
