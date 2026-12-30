// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.matchAudioTrack

internal class TrackDefaults(
	private val player: NMVideoPlayer,
	private val ownSubtitle: suspend (SubtitleTrack?) -> Unit,
) {
	var subtitlePreference: SubtitleAsk? = null

	suspend fun applyDefaultTracks() {
		val config: PlayerConfig = player.options()
		val choice = subtitlePreference
		if (choice == null) {
			config.defaultSubtitleLanguage?.let { wanted -> applyDefaultSubtitle(wanted) } ?: followAudio()
		} else {
			val matched = matchingSubtitle(choice.track)
			if (matched != player.subtitle()) ownSubtitle(matched)
		}

		val context = player.context
		val preferred: String? = context.engineItem?.let(context.preferredAudioLanguageFor)
		val wanted: String = preferred ?: config.defaultAudioLanguage ?: return
		val tracks: List<AudioTrack> = player.audioTracks()
		val track = matchAudioTrack(tracks, wanted) ?: return
		if (track.id != player.audioTrack()?.id) player.audioTrack(track)
	}

	suspend fun followAudio() {
		val current = player.subtitle()
		if (subtitlePreference != null || player.options().defaultSubtitleLanguage != null) return
		if (current != null && !current.isForced()) return
		val language = player.audioTrack()?.language ?: return
		val signs = player.subtitles().filter { it.isForced() }
		val matching = matchLanguage(signs.map { it.language }, language)?.let(signs::get)
		if (matching != current) ownSubtitle(matching)
	}

	suspend fun chooseSubtitleAgain(chosen: SubtitleTrack?) {
		val choice = subtitlePreference
		val isTurnedOff: Boolean = choice != null && choice.track == null
		if (chosen == null && isTurnedOff) return

		val again: SubtitleTrack? = matchingSubtitle(choice?.track ?: chosen?.takeUnless { it.isForced() })
		if (again != null) return ownSubtitle(again)

		if (chosen != null) ownSubtitle(null)
		player.options().defaultSubtitleLanguage?.let { wanted -> applyDefaultSubtitle(wanted) } ?: followAudio()
	}

	private fun matchingSubtitle(track: SubtitleTrack?): SubtitleTrack? =
		track?.let { sameSubtitleIn(player.subtitles(), it) }

	private suspend fun applyDefaultSubtitle(wanted: String) {
		val tracks: List<SubtitleTrack> = player.subtitles()
		val index: Int = matchLanguage(tracks.map { it.language }, wanted) ?: return
		ownSubtitle(tracks[preferFullVariant(tracks, index)])
	}
}
