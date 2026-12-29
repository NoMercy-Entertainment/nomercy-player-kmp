// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Android refuses a pattern with a loose brace and throws when it is built. The JVM takes it, so no
// other test on a computer can see it.
class AndroidPatternsTest {
	private val patternLiteral = Regex("""Regex\(\s*(?:"{3}(.*?)"{3}|"((?:[^"\\]|\\.)*)")""", RegexOption.DOT_MATCHES_ALL)
	private val legalBraces =
		listOf(
			Regex("""\$\{[^{}]*\}"""),
			Regex("""\\+[pPxu]\{[^{}]*\}"""),
			Regex("""\\+[{}]"""),
			Regex("""\{\d+(?:,\d*)?\}"""),
			Regex("""\[\^?\]?[^\]]*\]"""),
		)

	private fun hasLooseBrace(pattern: String): Boolean =
		legalBraces.fold(pattern) { rest, legal -> legal.replace(rest, "") }.any { it == '{' || it == '}' }

	private fun shippedPatterns(): List<Pair<String, String>> =
		File("..")
			.walkTopDown()
			.onEnter { it.name != "build" && it.name != "node_modules" }
			.filter { it.extension == "kt" && "Main${File.separator}" in it.path }
			.flatMap { file ->
				patternLiteral.findAll(file.readText()).map { match -> file.name to match.groupValues.drop(1).joinToString("") }
			}.toList()

	@Test
	fun aLooseBraceIsSeenAndALegalOneIsNot() {
		assertTrue(hasLooseBrace("""\{(\w+)}"""))
		assertTrue(hasLooseBrace("""{(\w+)\}"""))
		assertEquals(false, hasLooseBrace("""\{(\w+)\}[{}]a{2,3}\p{L}"""))
	}

	@Test
	fun everyShippedPatternIsOneAndroidTakes() {
		val patterns = shippedPatterns()
		assertTrue(patterns.size >= 40, "expected at least 40 patterns in the sources, found ${patterns.size}")
		assertEquals(emptyList(), patterns.filter { (_, pattern) -> hasLooseBrace(pattern) })
	}
}
