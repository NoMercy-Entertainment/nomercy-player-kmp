// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.media.normalizeLanguage
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.QualityMode
import tv.nomercy.player.core.ports.SubtitleTrack

/** The sound and subtitles of the source that plays, for the source that comes after it. */
internal class ViewerChoice(
	private val player: ComposedPlayer,
) {
	private val sound: AudioTrack? = player.audioTrack()
	private val subtitle: SubtitleTrack? = player.subtitle()

	val soundLanguage: String? get() = sound?.language?.ifBlank { null }

	/** Another file has its own lists, so a track is found by its language, best with its label too. */
	suspend fun putBack() {
		val tracks: List<AudioTrack> = player.audioTracks()
		val sameSound: AudioTrack? =
			tracks.firstOrNull { it.language == sound?.language && it.label == sound.label }
				?: tracks.firstOrNull { isSameLanguage(it.language, sound?.language) }
		if (sameSound != null && sameSound != player.audioTrack()) player.audioTrack(sameSound)

		val texts: List<SubtitleTrack> = player.subtitles()
		val sameSubtitle: SubtitleTrack? =
			texts.firstOrNull { it.language == subtitle?.language && it.label == subtitle.label }
				?: texts.firstOrNull { isSameLanguage(it.language, subtitle?.language) }
		if (sameSubtitle != player.subtitle()) player.putSubtitleBack(sameSubtitle)
	}
}

/** The quality is the viewer's own pick, so the player does not move away from it by itself. */
internal val ComposedPlayer.hasPickedQuality: Boolean get() = qualityMode() == QualityMode.MANUAL

private fun isSameLanguage(
	language: String,
	wanted: String?,
): Boolean = !wanted.isNullOrBlank() && normalizeLanguage(language) == normalizeLanguage(wanted)
