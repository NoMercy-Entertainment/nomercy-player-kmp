// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.StateError
import tv.nomercy.player.core.errors.facts
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformEnvironmentTest {
	@AfterTest
	fun tearDown() = PlatformEnvironment.reset()

	@Test
	fun askingBeforeAnythingIsInstalledFailsWithACodeAndTheFix() {
		PlatformEnvironment.reset()

		val failure = assertFailsWith<StateError> { PlatformEnvironment.requireContext() }

		assertEquals(CoreErrorCodes.PLATFORM_CONTEXT_MISSING, failure.code)
		assertEquals(Part.ENGINE, failure.facts?.part)
		assertTrue(failure.message.orEmpty().contains("PlatformEnvironment.install"))
	}

	@Test
	fun withNoProofBothKnownCausesAreNamedAndNeitherIsClaimed() {
		val message: String = contextMissing(processName = null).message.orEmpty()

		assertTrue(message.contains("Android application context"), message)
		assertTrue(message.contains("androidx.startup is disabled"), message)
		assertTrue(message.contains("android:process"), message)
		assertTrue(message.contains("Known causes"), message)
		assertNull(contextMissing(processName = null).facts?.processName)
	}

	@Test
	fun aSecondProcessIsNamedAsTheCause() {
		val failure: StateError = contextMissing(processName = "com.example.app:playback")

		assertEquals("com.example.app:playback", failure.facts?.processName)
		assertTrue(failure.message.orEmpty().contains("com.example.app:playback"))
		assertTrue(failure.message.orEmpty().contains("main process"))
		assertFalse(failure.message.orEmpty().contains("is disabled"))
	}

	@Test
	fun onlyAProcessWithASuffixIsASecondProcess() {
		assertEquals("com.example.app:playback", secondProcessOf("com.example.app:playback"))
		assertNull(secondProcessOf("com.example.app"))
		assertNull(secondProcessOf(null))
	}

	@Test
	fun aPortCanAskWhetherThereIsOneWithoutRiskingAThrow() {
		PlatformEnvironment.reset()

		assertFalse(PlatformEnvironment.isInstalled())
	}
}
