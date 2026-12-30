// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.yield

private const val DEFAULT_STYLE_COLUMN = 3
private const val SCAN_BATCH = 512
private val overrideTag = Regex("""\\(fn|r)([^\\}]+)""")

/** Read one line at a time so a large track never needs a second full-size buffer. */
internal class DialogueFonts {
	private val styles = mutableMapOf<String, String>()
	private val used = linkedSetOf<String>()
	private var styleColumn = DEFAULT_STYLE_COLUMN
	private var events = false

	suspend fun read(bytes: ByteArray): Set<String> {
		var start = 0
		var lines = 0
		for (index in bytes.indices) {
			val char = bytes[index].toInt()
			if (char != '\n'.code && char != '\r'.code) continue
			if (index > start) line(bytes.decodeToString(start, index).trim())
			start = index + 1
			if (++lines % SCAN_BATCH == 0) yield()
		}
		if (start < bytes.size) line(bytes.decodeToString(start).trim())
		return used
	}

	private fun line(text: String) {
		when {
			text.startsWith('[') -> events = text.equals("[Events]", ignoreCase = true)
			text.startsWith("Style:", ignoreCase = true) -> {
				val fields = text.substringAfter(':').split(',', limit = 3)
				if (fields.size >= 2) styles[fields.first().trim().lowercase()] = fields[1].trim().removePrefix("@")
			}

			events && text.startsWith("Format:", ignoreCase = true) -> {
				val columns = text.substringAfter(':').split(',')
				styleColumn = columns.indexOfFirst { it.trim().equals("style", ignoreCase = true) }
			}

			events && text.startsWith("Dialogue:", ignoreCase = true) -> dialogue(text)
		}
	}

	private fun dialogue(text: String) {
		val style = text.substringAfter(':').splitToSequence(',').elementAtOrNull(styleColumn)
		val name = style?.trim()?.removePrefix("*")?.lowercase()
		(styles[name] ?: styles["default"])?.let(used::add)
		for (tag in overrideTag.findAll(text)) {
			val value = tag.groupValues[2].trim()
			val family = if (tag.groupValues[1] == "fn") value.removePrefix("@") else styles[value.lowercase()]
			family?.let(used::add)
		}
	}
}
