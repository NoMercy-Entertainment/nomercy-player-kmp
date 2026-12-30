// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.delay

// The one crossfade, driven by every engine that can play two things at once.
//
// Written once on purpose. A fade is a handful of lines and three engines would
// each get them subtly differently — a step count here, a rounding there — and
// the result is a transition that sounds right on a phone and dips on a desktop,
// which nobody can reproduce because nobody plays the same track on both.
//
// The step is a fixed budget rather than a frame callback, which is what makes
// it deterministic: a test drives it under a virtual clock and gets exactly the
// same ramp the device does.
public class EqualPowerCrossfader(
	private val stepMs: Long = DEFAULT_STEP_MS,
) {
	// The three things that vary per transition, together. Separately they were
	// five positional arguments at the call site, two of which are numbers —
	// which is how a duration ends up in the volume.
	public data class Fade(
		val startVolume: Float,
		val durationMs: Long,
		val curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
	)

	private class Ramp(
		val outgoing: GainSink,
		val incoming: GainSink,
		val fade: Fade,
	) {
		var volume = fade.startVolume
		private var progress = 0.0

		fun applyGains(fraction: Double = progress) {
			progress = fraction
			incoming.gain(volume * fade.curve.gain(progress).toFloat())
			outgoing.gain(volume * fade.curve.gain(1.0 - progress).toFloat())
		}
	}

	private var running: Ramp? = null

	internal fun volume(
		current: MediaBackend,
		value: Float,
	) {
		val ramp = running ?: return current.volume(value)
		ramp.volume = value
		ramp.applyGains()
	}

	/** Ends a running fade where it is: [run] answers false, and the outgoing handle is back at its own volume. */
	public fun cancel() {
		val ramp: Ramp = running ?: return
		running = null
		ramp.outgoing.gain(ramp.volume)
	}

	// Ramps [outgoing] down and [incoming] up over [durationMs], then releases
	// the outgoing handle. False when [cancel] ended it: the caller keeps the
	// outgoing handle and swaps nothing.
	//
	// Both gains are computed from the same progress rather than one from the
	// other, so the curve's own guarantee — in² + out² = 1 for equal power —
	// holds at every step instead of accumulating rounding across the fade.
	public suspend fun run(
		outgoing: GainSink,
		incoming: GainSink,
		fade: Fade,
	): Boolean {
		val ramp = Ramp(outgoing, incoming, fade)
		running = ramp
		try {
			// Silence first, so the incoming track cannot be heard at full volume
			// for the instant between starting it and the first ramp step.
			incoming.gain(0f)
			incoming.play()

			var elapsed: Long = 0
			while (running === ramp && elapsed < fade.durationMs) {
				ramp.applyGains(elapsed.toDouble() / fade.durationMs)

				delay(stepMs)
				elapsed += stepMs
			}

			if (running !== ramp) return false
			finish(outgoing, incoming, ramp.volume)
			return true
		} finally {
			if (running === ramp) running = null
		}
	}

	// The endpoints are set exactly rather than left wherever the last step
	// landed. A fade whose duration is not a whole number of steps otherwise
	// ends a fraction short, and a track that stays at 0.02 gain is a track a
	// listener can still hear under the next one.
	private fun finish(
		outgoing: GainSink,
		incoming: GainSink,
		startVolume: Float,
	) {
		incoming.gain(startVolume)
		outgoing.gain(0f)
		outgoing.releaseAfterFade()
	}

	private companion object {
		// Sixteen milliseconds is a frame at sixty hertz. Finer is inaudible and
		// costs a wake-up per step; coarser is a staircase you can hear.
		const val DEFAULT_STEP_MS = 16L
	}
}
