// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.CancellationException
import tv.nomercy.player.core.controllers.ComposedPlayer

internal enum class CastChoice { SUBTITLE, AUDIO, RATE }

/**
 * The subtitle, audio track and speed of a cast: what the player picks goes to
 * the television, and what the television picks shows at the player.
 */
internal class CastChoices(
	private val player: ComposedPlayer,
	private val session: CastSession,
	private val launch: (suspend () -> Unit) -> Unit,
	private val refused: (Throwable) -> Unit,
) {
	// What the television last said, in the player's own positions.
	private val reported: MutableMap<CastChoice, Double> = mutableMapOf()

	// What it was last asked or said, so nothing is sent back to where it came from.
	private val wanted: MutableMap<CastChoice, Double> = mutableMapOf()

	private var latest: CastReceiverSettings = CastReceiverSettings()
	private var active: Boolean = false

	// A resumed session is followed: its choices are taken, the player's are not sent.
	private var adopt: Boolean = false

	var reports: Boolean = true

	/** A new session or load: the next report is the first. */
	fun reset(adopted: Boolean) {
		active = true
		adopt = adopted
		latest = CastReceiverSettings()
		reported.clear()
		wanted.clear()
		if (reports) return
		// Nothing will be reported, so what the player has now is what a refusal returns to.
		for (choice in CastChoice.entries) local(choice)?.let { reported[choice] = it }
		wanted.putAll(reported)
	}

	fun stop() {
		active = false
	}

	fun heard(settings: CastReceiverSettings) {
		if (!active) return
		latest = settings
		tvTrack(CastTrackType.TEXT)?.let { take(CastChoice.SUBTITLE, it) }
		tvTrack(CastTrackType.AUDIO)?.let { take(CastChoice.AUDIO, it) }
		// A paused television may report 0, which is no speed anyone picked.
		settings.playbackRate?.takeIf { it > 0.0 }?.let { take(CastChoice.RATE, it) }
	}

	/** The player picked a subtitle, an audio track or a speed. */
	fun chose(choice: CastChoice) {
		val value: Double = local(choice) ?: return
		// Before the first report there is nothing to compare with; that report sends it.
		val known: Boolean = active && choice in reported
		if (known && value != wanted[choice]) ask(choice, value)
	}

	private fun local(choice: CastChoice): Double? =
		when (choice) {
			CastChoice.RATE -> player.playbackRate()
			CastChoice.SUBTITLE -> player.subtitle()?.let { position(player.subtitles().indexOf(it)) } ?: OFF
			CastChoice.AUDIO -> player.audioTrack()?.let { position(player.audioTracks().indexOf(it)) }
		}

	private fun own(type: CastTrackType): List<NamedTrack> =
		if (type == CastTrackType.TEXT) {
			player.subtitles().map { NamedTrack(it.language, it.label) }
		} else {
			player.audioTracks().map { NamedTrack(it.language, it.label) }
		}

	// Null while not said, and for a track the player does not have.
	private fun tvTrack(type: CastTrackType): Double? {
		val theirs: List<CastTrack> = latest.tracks?.filter { it.type == type } ?: return null
		val playing: Int = theirs.indexOfFirst { it.id in latest.activeTrackIds }
		if (playing < 0) return OFF.takeIf { type == CastTrackType.TEXT }
		return matching(theirs.named(), own(type), playing)?.toDouble()
	}

	private fun take(
		choice: CastChoice,
		value: Double,
	) {
		val before: Double? = reported[choice]
		if (value == before) return
		reported[choice] = value
		wanted[choice] = value

		if (before != null || adopt) {
			apply(choice, value)
			return
		}

		// A single audio track is nothing anyone picked.
		val picked: Boolean = choice != CastChoice.AUDIO || player.audioTracks().size > 1
		local(choice)?.takeIf { it != value && picked }?.let { ask(choice, it) }
	}

	private fun apply(
		choice: CastChoice,
		value: Double,
	) {
		if (value == local(choice)) return
		launch {
			when (choice) {
				CastChoice.RATE -> player.playbackRate(value)
				CastChoice.SUBTITLE -> player.subtitle(player.subtitles().getOrNull(value.toInt()))
				CastChoice.AUDIO -> player.audioTracks().getOrNull(value.toInt())?.let { player.audioTrack(it) }
			}
		}
	}

	// The television keeps what it had, and the player goes back to it.
	private fun keep(
		choice: CastChoice,
		cause: Throwable,
	) {
		refused(cause)
		val value: Double = reported[choice] ?: return
		wanted[choice] = value
		apply(choice, value)
	}

	private fun ask(
		choice: CastChoice,
		value: Double,
	) {
		wanted[choice] = value
		if (choice == CastChoice.RATE) {
			send(choice) { session.setPlaybackRate(value) }
			return
		}
		val ids: List<Long>? = trackIds(choice)
		if (ids == null && reports) {
			keep(choice, noTrack(choice, value))
		} else {
			send(choice) { session.setActiveTracks(ids.orEmpty()) }
		}
	}

	// A file of a kind no Cast receiver draws is not a missing track.
	private fun noTrack(
		choice: CastChoice,
		value: Double,
	): CastException {
		val file: String? =
			player
				.subtitles()
				.getOrNull(value.toInt())
				?.url
				.takeIf { choice == CastChoice.SUBTITLE }
		return if (file != null && subtitleFormat(file) != VTT) {
			CastException(CastErrorCodes.UNSUPPORTED, "cast-tracks-failed-unsupported-kind")
		} else {
			CastException(CastErrorCodes.REFUSED, "cast-tracks-failed-no-track")
		}
	}

	// Every track that is to play; null when the television has none for the changed choice.
	private fun trackIds(changed: CastChoice): List<Long>? {
		val ids: MutableList<Long> = mutableListOf()
		for ((choice, type) in TRACK_CHOICES) {
			val value: Double? = wanted[choice]
			if (value == OFF) continue
			val theirs: List<CastTrack> = latest.tracks.orEmpty().filter { it.type == type }
			val found: CastTrack? =
				value?.let { matching(own(type), theirs.named(), it.toInt()) }?.let(theirs::getOrNull)
			when {
				found != null -> ids += found.id
				choice == changed -> return null
				// Nothing picked here: the television keeps the track it has.
				else -> ids += theirs.map { it.id }.filter { it in latest.activeTrackIds }
			}
		}
		return ids
	}

	private fun send(
		choice: CastChoice,
		command: suspend () -> Unit,
	) {
		launch {
			runCatching { command() }.onFailure {
				if (it is CancellationException) throw it
				keep(choice, it)
			}
		}
	}
}

private const val OFF: Double = -1.0

private val TRACK_CHOICES: List<Pair<CastChoice, CastTrackType>> =
	listOf(CastChoice.SUBTITLE to CastTrackType.TEXT, CastChoice.AUDIO to CastTrackType.AUDIO)

private class NamedTrack(
	val language: String,
	val label: String,
) {
	val primary: String = language.lowercase().substringBefore('-')
}

private fun position(index: Int): Double? = index.takeIf { it >= 0 }?.toDouble()

private fun List<CastTrack>.named(): List<NamedTrack> = map { NamedTrack(it.language.orEmpty(), it.name.orEmpty()) }

/** The position in [to] of the track `from[index]`: by language, then by name, then by order. */
private fun matching(
	from: List<NamedTrack>,
	to: List<NamedTrack>,
	index: Int,
): Int? {
	val wanted: NamedTrack = from.getOrNull(index) ?: return null
	val same: List<Int> = to.indices.filter { to[it].primary == wanted.primary }
	val nth: Int = from.take(index).count { it.primary == wanted.primary }
	return same.firstOrNull { to[it].label == wanted.label } ?: same.getOrNull(nth)
}
