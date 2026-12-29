// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

internal class MpvPlaybackTransitions(
	private val backend: MpvVideoBackend,
	private val bus: StringEventBus,
	private val tracks: MpvTracks,
	private val signs: MpvSignTeller,
) {
	private val playingLevel = PlayingLevel(bus)
	private var lastEdition: Int? = null
	private var lastTime: Double = -1.0
	private var lastPaused: Boolean? = null
	private var lastEnded: Boolean = false
	private var lastWaiting: Boolean = false
	private var lastDuration: Double = 0.0
	private var announcedMetadata: Boolean = false
	private var lastSubtitleTracks: List<SubtitleTrack> = emptyList()
	private var lastAudioTrack: AudioTrack? = null

	fun restartEdition() {
		playingLevel.restart()
		lastEdition = null
	}

	fun newFile() {
		lastTime = -1.0
		announcedMetadata = false
		lastEnded = false
		lastSubtitleTracks = emptyList()
		// The next song may read the same as this one and is still a change.
		lastAudioTrack = null
	}

	fun announceMetadataOnce() {
		val duration: Double = backend.duration()
		if (duration <= 0.0 && !isUnbounded(backend.property("duration"))) return
		if (announcedMetadata) {
			if (!CanonicalBackendEvent.isNewLength(lastDuration, duration)) return
			lastDuration = duration
			bus.emit(CanonicalBackendEvent.DURATION_CHANGE)
			return
		}

		announcedMetadata = true
		lastDuration = duration
		if (duration == 0.0) bus.emit(CanonicalBackendEvent.LIVE)
		bus.emit(BackendEvents.LOADED_METADATA)
		bus.emit(BackendEvents.CAN_PLAY)
	}

	fun announcePlayState(): Boolean {
		val paused: Boolean = backend.flag("pause")
		if (lastPaused == paused) return paused

		lastPaused = paused
		bus.emit(if (paused) BackendEvents.PAUSE else BackendEvents.PLAY)
		if (!paused) bus.emit(BackendEvents.PLAYING)
		return paused
	}

	fun announceStall() {
		val waiting: Boolean = backend.flag("paused-for-cache")
		if (waiting && !lastWaiting) bus.emit(BackendEvents.WAITING)
		// mpv raises nothing when the cache is full again.
		val isFilledAgain: Boolean = !waiting && lastWaiting
		if (isFilledAgain) signs.dataCameBack()
		if (isFilledAgain && lastPaused != true) bus.emit(BackendEvents.PLAYING)
		lastWaiting = waiting
	}

	fun announceSubtitleTracks() {
		val available: List<SubtitleTrack> = backend.subtitleTracks()
		if (available == lastSubtitleTracks) return
		lastSubtitleTracks = available
		bus.emit(CanonicalBackendEvent.SUBTITLE_TRACKS)
	}

	fun announceAudioTrack() {
		val playing: AudioTrack? = backend.audioTrack()
		if (playing == lastAudioTrack) return
		lastAudioTrack = playing
		bus.emit(CanonicalBackendEvent.AUDIO_SELECTION_APPLIED)
	}

	fun announceTime() {
		val now: Double = backend.property("time-pos")?.toDoubleOrNull() ?: return
		if (now == lastTime) return

		lastTime = now
		if (lastPaused == false) announceEdition()
		bus.emit(BackendEvents.TIME_UPDATE, now)
	}

	private fun announceEdition() {
		val edition = tracks.currentEdition() ?: return
		if (edition == lastEdition) return
		val levels = tracks.renditions()
		if (edition in levels.indices && levels[edition].height > 0) {
			lastEdition = edition
			playingLevel.seen(levels, edition)
		}
	}

	fun announceEnd() {
		val ended: Boolean = backend.flag("eof-reached")
		if (ended && !lastEnded) bus.emit(BackendEvents.ENDED)
		lastEnded = ended
	}
}
