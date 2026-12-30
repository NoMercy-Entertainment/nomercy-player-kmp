// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.AudioTrack

/** What one engine plays at this moment, and what it does to the samples on the way out. */
internal class EngineSound(
	private val session: BitPerfectSession,
	private val isEqualized: () -> Boolean,
) {
	@Volatile
	var track: AudioTrack? = null
		private set

	/** False when nothing is loaded, or when it played to its end. */
	@Volatile
	var isRunning: Boolean = false
		private set

	/** The samples go out in 24 bits. When false, 16 bits is all the equalizer and the speed can work with. */
	@Volatile
	var isHighResolution: Boolean = false
		private set

	@Volatile private var decoded: PcmFormat? = null

	@Volatile private var fileBitDepth: Int? = null

	@Volatile private var isFullVolume: Boolean = true

	@Volatile private var isNormalSpeed: Boolean = true

	@Volatile private var isFadingIn: Boolean = false

	/** Null when the file does not tell its depth, or has none, as every lossy one. */
	fun file(bitDepth: Int?) {
		fileBitDepth = bitDepth
		session.changed()
	}

	fun decoded(format: PcmFormat?) {
		decoded = format
		session.changed()
	}

	/** The decoder gave a value that no 24-bit file holds. */
	fun foundInexactValue() {
		decoded = decoded?.copy(isFloat = true)
		fileBitDepth = null
		session.changed()
	}

	fun volume(value: Float) {
		if (isFullVolume == (value == 1f)) return
		isFullVolume = value == 1f
		session.changed()
	}

	fun normalSpeed(isNormal: Boolean) {
		if (isNormalSpeed == isNormal) return
		isNormalSpeed = isNormal
		session.changed()
	}

	/** The equalizer or the output of the track is another one now. */
	fun judgeAgain(): Unit = session.changed()

	var routeChanged: () -> Unit = {}

	fun built(track: AudioTrack) {
		this.track = track
		isRunning = true
		isFadingIn = true
		session.changed()
	}

	/** Media3 changed the first samples of the track, and the last of those was played. */
	fun fadedIn() {
		if (!isFadingIn) return
		isFadingIn = false
		session.changed()
	}

	/** Not a reason to judge: a seek builds the next track right away. */
	fun released(track: AudioTrack) {
		if (this.track === track) this.track = null
	}

	fun running(isRunning: Boolean) {
		this.isRunning = isRunning
		session.changed()
	}

	fun playing(): Unit = session.playing()

	fun takes(matches: (PcmFormat) -> Boolean): Boolean = session.takes(matches)

	/** Called by the session, with its lock held. */
	fun choosePath(takes: (PcmFormat) -> Boolean) {
		val format: PcmFormat? = decoded?.ofFile(fileBitDepth)
		isHighResolution =
			format?.bitDepth == HIGH_RESOLUTION_DEPTH &&
			!isEqualized() &&
			isNormalSpeed &&
			takes(format)
	}

	fun played(changes: Set<BitPerfectReason>): PlayedSound? =
		track?.takeIf { isRunning }?.let { playing ->
			PlayedSound(
				decoded = decoded?.ofFile(fileBitDepth),
				delivered = playing.format.toPcmFormat(),
				fileBitDepth = fileBitDepth,
				changes =
					changes +
						setOfNotNull(
							BitPerfectReason.SOFTWARE_GAIN.takeIf { !isFullVolume },
							BitPerfectReason.EFFECTS.takeIf { isEqualized() },
							BitPerfectReason.SPEED.takeIf { !isNormalSpeed },
							BitPerfectReason.OFFLOAD.takeIf { playing.isOffloadedPlayback },
							BitPerfectReason.FADE_IN.takeIf { isFadingIn },
						),
			)
		}
}
