// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.i18n

import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.reasonTextKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ErrorTranslationsTest {
	@Test
	fun everyLanguageCoversExactlyTheViewerKeys() {
		val reasons = ReasonCode.entries.map(::reasonTextKey)
		val expected = reasons.toSet() + errorKeys.values + partKeys.values + PLAYER_PROBLEM_KEY + FALLBACK_KEY
		assertEquals(expected, errorTextKeys.toSet())
		assertEquals(expected.size, errorTextKeys.size)
		assertEquals(79, errorTranslations.size)

		for ((language, load) in errorTranslations) {
			val sentences = load()
			assertEquals(expected.size, sentences.size, language)
			sentences.forEachIndexed { index, text ->
				assertTrue(text.isNotBlank(), "$language ${errorTextKeys[index]}")
			}
		}
	}
}
