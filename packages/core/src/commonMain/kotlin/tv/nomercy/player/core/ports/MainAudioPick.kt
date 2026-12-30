// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.media.normalizeLanguage
import tv.nomercy.player.core.media.sameLanguageTag

/** The best track in [language]. A track of the same region wins; without one, "en" also takes "en-US". */
public fun matchAudioTrack(
	tracks: List<AudioTrack>,
	language: String,
	label: String? = null,
	maxOutputChannels: Int = Int.MAX_VALUE,
): AudioTrack? {
	val wanted = normalizeLanguage(language) ?: return null
	val spoken = tracks.filter { it.candidate?.playable != false && normalizeLanguage(it.language) == wanted }
	val matches = spoken.filter { sameLanguageTag(it.language, language) }.ifEmpty { spoken }
	val explicit = matches.singleOrNull { it.label == label && it.label.isNotBlank() }
	if (explicit != null) return explicit
	val candidates =
		matches.map { track ->
			track.candidate?.copy(language = language)
				?: AudioPickCandidate(
					language = language,
					label = track.label,
					isDefault = track.default == true,
					isCommentaryRole = false,
					channels = track.channels,
					decodesNatively = false,
					isUnmixedLossless = track.isLossless,
				)
		}
	return MainAudioPick.pick(candidates, 0, maxOutputChannels)?.let(matches::get)
}

// One audio track as the pick sees it: values only, so the rule is provable
// without an engine.
internal data class AudioPickCandidate(
	val language: String,
	val label: String,
	val isDefault: Boolean,
	val isCommentaryRole: Boolean,
	val channels: Int,
	val decodesNatively: Boolean,
	val playable: Boolean = true,
	/** Lossless, wished unmixed, and the output can take it that way. */
	val isUnmixedLossless: Boolean = false,
)

// Which track of one language plays when nobody chose one.
internal object MainAudioPick {
	// The index into `candidates` to play, or null when none is playable.
	// The language is the one of `current` (what the engine selected from the
	// viewer's preference), so the language decision stays where it was.
	fun pick(
		candidates: List<AudioPickCandidate>,
		current: Int,
		maxOutputChannels: Int,
	): Int? {
		val language: String = candidates.getOrNull(current)?.language?.let(::primaryLanguage) ?: return null
		// sortedWith is stable, so the last key is the file order.
		return candidates.indices
			.filter { candidates[it].playable && primaryLanguage(candidates[it].language) == language }
			.sortedWith(
				compareBy<Int> { isCommentary(candidates[it]) }
					.thenByDescending { candidates[it].isUnmixedLossless }
					.thenByDescending { candidates[it].isDefault }
					.thenByDescending { minOf(candidates[it].channels, maxOutputChannels) }
					.thenByDescending { candidates[it].decodesNatively },
			).firstOrNull()
	}

	internal fun primaryLanguage(tag: String): String = tag.substringBefore('-').lowercase()

	private fun isCommentary(track: AudioPickCandidate): Boolean =
		track.isCommentaryRole ||
			COMMENTARY_WORDS.containsMatchIn(track.label) ||
			AD_ABBREVIATION.containsMatchIn(track.label)

	private val COMMENTARY_WORDS: Regex =
		Regex("""commentary|descriptive|audio[\s-]*description""", RegexOption.IGNORE_CASE)

	// Upper case only, so a word like "ad" in a title is not a description track.
	private val AD_ABBREVIATION: Regex = Regex("""\bAD\b""")
}
