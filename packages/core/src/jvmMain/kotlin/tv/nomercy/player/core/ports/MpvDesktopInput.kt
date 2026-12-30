// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.stream.MasterPlaylistRewriter
import tv.nomercy.player.core.stream.VIDEO_CODECS
import java.io.File
import java.io.IOException
import java.net.URI

private const val VARIANT = "#EXT-X-STREAM-INF:"
private const val PART = "#EXT-X-PART:"
private const val DISCONTINUITY = "#EXT-X-DISCONTINUITY"
private val AUDIO_CODECS = setOf("mp4a", "aac", "ac-3", "ec-3", "ac-4", "opus", "flac", "alac", "vorbis", "mp3")

internal actual fun prepareMpvInput(
	source: MpvAddress,
	options: LoadOptions,
): MpvInput =
	try {
		when {
			source.lines != null -> remotePlaylist(source, options)
			!source.url.contains("://") -> localInput(source)
			else -> MpvInput(source)
		}
	} catch (_: IOException) {
		// Let mpv open the original and report any failure through the engine.
		MpvInput(source)
	} catch (_: IllegalArgumentException) {
		MpvInput(source)
	}

private fun remotePlaylist(
	source: MpvAddress,
	options: LoadOptions,
): MpvInput {
	val original = requireNotNull(source.lines)
	val lines = playlistLines(original, URI(source.url))
	val media = lines.any { it.startsWith("#EXTINF:") || it.startsWith(PART) }
	if (lines == original && !media) return MpvInput(source)
	return DesktopHlsStream(MpvAddress(source.url, lines), options).open()
}

internal fun playlistLines(
	lines: List<String>,
	address: URI,
): List<String> = selectVariants(expandVariables(lines, address))

private fun expandVariables(
	lines: List<String>,
	address: URI,
): List<String> {
	if (lines.none { it.startsWith("#EXT-X-DEFINE:") }) return lines
	val variables = mutableMapOf<String, String>()
	val parameters = address.rawQuery.orEmpty().split('&')
	val query = parameters.associate { it.substringBefore('=') to it.substringAfter('=', "") }
	return lines.map { line ->
		if (line.startsWith("#EXT-X-DEFINE:")) {
			val attributes = MasterPlaylistRewriter.attributesOf(line)
			val name = attributes["QUERYPARAM"] ?: attributes["NAME"]
			val value = attributes["VALUE"] ?: query[name]
			if (name != null && value != null) variables["{\$$name}"] = value
		}
		variables.entries.fold(line) { text, entry -> text.replace(entry.key, entry.value) }
	}
}

private fun selectVariants(lines: List<String>): List<String> {
	val tags = lines.filter { it.startsWith(VARIANT) }
	if (tags.none(::hasKnownCodec)) return lines
	var skipping = false
	return lines.filter { line ->
		when {
			line.startsWith(VARIANT) -> {
				skipping = !hasKnownCodec(line) && "CODECS=" in line
				!skipping
			}
			line.isEmpty() || line.startsWith('#') -> true
			else -> (!skipping).also { skipping = false }
		}
	}
}

private fun hasKnownCodec(line: String): Boolean {
	val codecs = MasterPlaylistRewriter.attributesOf(line)["CODECS"] ?: return false
	return codecs.split(',').any {
		val name = it.trim().substringBefore('.').lowercase()
		name in VIDEO_CODECS || name in AUDIO_CODECS
	}
}

// A complete segment supersedes its parts. Keep the key and map tags in their original order.
internal fun withPendingParts(lines: List<String>): List<String> {
	val last = lines.indexOfLast { it.startsWith("#EXTINF:") }
	return buildList {
		lines.forEachIndexed { index, line ->
			if (!line.startsWith(PART)) {
				add(line)
			} else if (index > last) {
				addPart(MasterPlaylistRewriter.attributesOf(line))
			}
		}
	}
}

private fun MutableList<String>.addPart(attributes: Map<String, String>) {
	val duration = attributes["DURATION"]?.toDoubleOrNull() ?: return
	val path = attributes["URI"] ?: return
	if (attributes["GAP"] == "YES") add("#EXT-X-GAP")
	add("#EXTINF:$duration,")
	attributes["BYTERANGE"]?.let { add("#EXT-X-BYTERANGE:$it") }
	add(path)
}

private fun localInput(source: MpvAddress): MpvInput {
	val file = File(source.url)
	if (!file.isFile) return MpvInput(source)
	if (file.extension.lowercase() in setOf("ogg", "opus")) return openOpus(source, file)
	return if (isMpvPlaylist(source.url)) localPlaylist(source, file) else MpvInput(source)
}

private fun localPlaylist(
	source: MpvAddress,
	file: File,
): MpvInput {
	val lines = file.readLines().map(String::trim)
	val playlist = MpvAddress(source.url, lines)
	return MpvInput(playlist, independentClips(file, lines) ?: source.url)
}

// A discontinuous transport stream can change codec. Give each independent clip its own demuxer.
private fun independentClips(
	file: File,
	lines: List<String>,
): String? {
	if (DISCONTINUITY !in lines || "#EXT-X-ENDLIST" !in lines) return null
	val paths = lines.filter { it.isNotBlank() && !it.startsWith('#') }
	val separate = paths.size == lines.count { it == DISCONTINUITY } + 1
	val simple = lines.none { it.startsWith("#EXT-X-KEY:") || it.startsWith("#EXT-X-BYTERANGE:") }
	if (!separate || !simple) return null
	return clips(file, paths)
}

private fun clips(
	file: File,
	paths: List<String>,
): String? {
	if (paths.any { !it.endsWith(".ts") || !file.resolveSibling(it).isFile }) return null
	return paths.joinToString(";", prefix = "edl://") {
		val path = file.resolveSibling(it).absolutePath
		"%${path.toByteArray().size}%$path"
	}
}
