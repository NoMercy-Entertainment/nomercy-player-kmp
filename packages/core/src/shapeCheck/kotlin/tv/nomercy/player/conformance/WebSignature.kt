// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.conformance

// Reads the contract's TypeScript signature text: per overload, how many arguments and what comes back.
internal object WebSignature {
	fun overloads(signature: String): List<ContractShape.Accepts> {
		val text: String = signature.trim()
		val written: List<String> =
			if (text.startsWith("{")) split(text.removePrefix("{").removeSuffix("}"), ';') else listOf(text)

		return written.flatMap(::overload)
	}

	private fun overload(text: String): List<ContractShape.Accepts> {
		val opened: Int = indexAtTopLevel(text, '(')
		if (opened < 0) return emptyList()

		val closed: Int = closing(text, opened)
		val parameters: List<String> = split(text.substring(opened + 1, closed), ',')
		val optional: Int = parameters.count { it.substringBefore(':').endsWith("?") || it.startsWith("...") }
		val answered: String =
			text
				.substring(closed + 1)
				.trim()
				.removePrefix("=>")
				.removePrefix(":")
				.trim()

		return split(answered, '|').map { ContractShape.Accepts(parameters.size - optional..parameters.size, answer(it)) }
	}

	private fun answer(type: String): ContractShape.Answer =
		when (type.removePrefix("Promise<").removeSuffix(">").trim()) {
			"void" -> ContractShape.Answer.NOTHING
			"this" -> ContractShape.Answer.PLAYER
			"boolean" -> ContractShape.Answer.FLAG
			else -> ContractShape.Answer.VALUE
		}

	private fun split(
		text: String,
		separator: Char,
	): List<String> {
		val parts = mutableListOf<String>()
		var depth = 0
		var from = 0
		text.indices.forEach { at ->
			depth += step(text, at)
			if (depth == 0 && text[at] == separator) {
				parts.add(text.substring(from, at))
				from = at + 1
			}
		}
		parts.add(text.substring(from))

		return parts.map { it.trim() }.filter { it.isNotEmpty() }
	}

	private fun indexAtTopLevel(
		text: String,
		wanted: Char,
	): Int {
		var depth = 0
		return text.indices.firstOrNull { at ->
			val found: Boolean = depth == 0 && text[at] == wanted
			depth += step(text, at)
			found
		} ?: -1
	}

	private fun closing(
		text: String,
		opened: Int,
	): Int {
		var depth = 0
		return (opened until text.length).first { at ->
			depth += step(text, at)
			depth == 0
		}
	}

	// The '>' of an arrow closes nothing.
	private fun step(
		text: String,
		at: Int,
	): Int =
		when (text[at]) {
			'(', '[', '{', '<' -> 1
			')', ']', '}' -> -1
			'>' -> if (at > 0 && text[at - 1] == '=') 0 else -1
			else -> 0
		}
}
