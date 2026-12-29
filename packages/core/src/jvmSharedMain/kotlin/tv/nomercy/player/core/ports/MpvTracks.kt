// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

private const val SELECTED = "yes"
private const val DEFAULT_CHANNELS = 2
private const val SHORT_DEPTH = 16
private val SHORT_SAMPLES: Set<String> = setOf("s16", "s16p")

/** The audio and subtitle rows of mpv's `track-list`, read one field at a time. */
internal class MpvTracks(
	private val property: (String) -> String?,
) {
	fun audio(): List<AudioTrack> =
		indicesOf("audio").map { index ->
			val codec: String? = field(index, "codec")
			AudioTrack(
				id = field(index, "id").orEmpty(),
				language = field(index, "lang") ?: "und",
				label = field(index, "title") ?: field(index, "lang") ?: "Audio",
				channels = field(index, "audio-channels")?.toIntOrNull() ?: DEFAULT_CHANNELS,
				codec = codec,
				sampleRateHz = field(index, "demux-samplerate")?.toIntOrNull(),
				bitDepth = losslessDepth(index, codec),
			)
		}

	fun subtitles(): List<SubtitleTrack> =
		indicesOf("sub").map { index ->
			SubtitleTrack(
				id = field(index, "id").orEmpty(),
				language = field(index, "lang") ?: "und",
				label = field(index, "title") ?: field(index, "lang") ?: "Subtitle",
				format = field(index, "codec") ?: "vtt",
				forced = field(index, "forced") == SELECTED,
			)
		}

	// mpv shows each HLS variant as an edition; its title carries the variant's height and bitrate.
	fun renditions(): List<QualityLevel> {
		val count: Int = property("edition-list/count")?.toIntOrNull() ?: 0
		return (0 until count).map { index ->
			MpvEditionTitle.parse(property("edition-list/$index/title").orEmpty())
		}
	}

	fun currentEdition(): Int? = property("current-edition")?.toIntOrNull()

	fun rendition(): QualityLevel? = currentEdition()?.let { renditions().getOrNull(it) }

	// Only 16 bits is certain: mpv decodes both 24 and 32 bits into 32-bit samples.
	private fun losslessDepth(
		index: Int,
		codec: String?,
	): Int? {
		val isPlaying: Boolean = isLosslessCodec(codec) && field(index, "selected") == SELECTED
		return SHORT_DEPTH.takeIf { isPlaying && property("audio-params/format") in SHORT_SAMPLES }
	}

	private fun indicesOf(type: String): List<Int> {
		val count: Int = property("track-list/count")?.toIntOrNull() ?: 0
		return (0 until count).filter { index -> field(index, "type") == type }
	}

	private fun field(
		index: Int,
		name: String,
	): String? = property("track-list/$index/$name")
}
