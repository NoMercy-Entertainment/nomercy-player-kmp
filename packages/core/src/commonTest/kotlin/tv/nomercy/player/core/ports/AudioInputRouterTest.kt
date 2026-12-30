// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AudioInputRouterTest {
	private class Inputs : AudioInputRouter {
		val active = mutableListOf<String>()
		val closed = mutableListOf<String>()

		override fun audioInputs(): Map<String, String> = mapOf("mic" to "Microphone", "usb" to "USB")

		override fun inputPermissionGranted(): Boolean = true

		override fun captureAudio(id: String): Flow<ShortArray> =
			flow {
				active += id
				try {
					emit(shortArrayOf(active.size.toShort()))
					awaitCancellation()
				} finally {
					active -= id
					closed += id
				}
			}
	}

	@Test
	fun switchingAndCancelingReleaseEachInputBeforeAnotherOpens() =
		runTest {
			val router = Inputs()
			val selected = MutableStateFlow<String?>("mic")
			val samples = mutableListOf<Short>()
			val job = backgroundScope.launch { router.captureAudio(selected).collect { samples += it.single() } }
			testScheduler.runCurrent()
			assertEquals(listOf("mic"), router.active)
			selected.value = "usb"
			testScheduler.runCurrent()
			assertEquals(listOf("usb"), router.active)
			job.cancel()
			testScheduler.runCurrent()
			assertEquals(listOf("mic", "usb"), router.closed)
			assertEquals(listOf<Short>(1, 1), samples)
			assertEquals(emptyList(), router.active)
		}
}
