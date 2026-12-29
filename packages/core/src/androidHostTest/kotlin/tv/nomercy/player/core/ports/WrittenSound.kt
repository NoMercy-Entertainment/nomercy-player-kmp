// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import tv.nomercy.player.core.device.PcmFormat
import tv.nomercy.player.core.device.toPcmFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.Duration
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal const val STUDIO_RATE = 96_000

/** Media3 fades every new track in over 20 ms. */
internal const val FADED_FRAMES = STUDIO_RATE / 50

private const val STEREO = 2
private const val BYTE_BITS = 8

/** Two channels of noise in 24 bits, the same for each test. */
internal fun studioSamples(
	frames: Int,
	seed: Int = 1,
): IntArray {
	val random = Random(seed)
	return IntArray(frames * STEREO) { random.nextInt(-(1 shl 23), 1 shl 23) }
}

/** The samples as a 24-bit file and a 24-bit output have them. */
internal fun IntArray.toPcm24(): ByteArray =
	ByteArray(size * PCM_24_BYTES) { index ->
		(this[index / PCM_24_BYTES] shr index % PCM_24_BYTES * BYTE_BITS).toByte()
	}

/** For at most 30 seconds. The threads of the player need real time, and Media3 reads the real clock too. */
internal fun inRealTime(
	advance: (Duration) -> Unit,
	isReached: () -> Boolean,
): Boolean {
	val started = TimeSource.Monotonic.markNow()
	var shownMs = 0L
	while (!isReached() && started.elapsedNow() < 30.seconds) {
		val passedMs: Long = started.elapsedNow().inWholeMilliseconds
		advance(Duration.ofMillis(passedMs - shownMs))
		shownMs = passedMs
	}
	return isReached()
}

/** What reached the outputs: one entry for each track that got sound. */
internal class WrittenSound : ShadowAudioTrack.OnAudioDataWrittenListener {
	class Track(
		val format: PcmFormat?,
	) {
		private val written = ByteArrayOutputStream()

		val bytes: ByteArray @Synchronized get() = written.toByteArray()

		@Synchronized
		fun add(data: ByteArray): Unit = written.write(data)
	}

	private val byOutput = LinkedHashMap<ShadowAudioTrack, Track>()

	val tracks: List<Track> @Synchronized get() = byOutput.values.toList()

	@Synchronized
	override fun onAudioDataWritten(
		audioTrack: ShadowAudioTrack,
		audioData: ByteArray,
		format: AudioFormat,
	): Unit = byOutput.getOrPut(audioTrack) { Track(format.toPcmFormat()) }.add(audioData)
}

/** Takes at most 100 frames at a time, as an output whose buffer is nearly full. */
@Implements(AudioTrack::class, minSdk = 34)
class NearlyFullAudioTrack : ShadowAudioTrack() {
	@Implementation
	public override fun native_write_native_bytes(
		audioData: ByteBuffer,
		positionInBytes: Int,
		sizeInBytes: Int,
		format: Int,
		blocking: Boolean,
	): Int {
		val accepted: Int = minOf(sizeInBytes, LARGEST_WRITE)
		return super.native_write_native_bytes(audioData, positionInBytes, accepted, format, blocking)
	}

	private companion object {
		const val LARGEST_WRITE = 100 * STEREO * PCM_24_BYTES
	}
}

/** Plays 24-bit sound at its own speed and holds a quarter of a second, as a real output does. */
@Implements(AudioTrack::class, minSdk = 34)
class PacedAudioTrack : ShadowAudioTrack() {
	private var startedMs: Long? = null
	private var writtenFrames: Int = 0

	private fun playedFrames(): Int {
		val started: Long = startedMs ?: return 0
		val passed: Long = (SystemClock.uptimeMillis() - started) * STUDIO_RATE / MILLIS_PER_SECOND
		return minOf(passed, writtenFrames.toLong()).toInt()
	}

	@Implementation
	public override fun play() {
		super.play()
		startedMs = startedMs ?: SystemClock.uptimeMillis()
	}

	@Implementation
	public override fun getPlaybackHeadPosition(): Int = playedFrames()

	@Implementation
	public override fun native_write_native_bytes(
		audioData: ByteBuffer,
		positionInBytes: Int,
		sizeInBytes: Int,
		format: Int,
		blocking: Boolean,
	): Int {
		val room: Int = (playedFrames() + HELD_FRAMES - writtenFrames) * STEREO * PCM_24_BYTES
		if (room <= 0) return 0
		val taken: Int =
			super.native_write_native_bytes(audioData, positionInBytes, minOf(sizeInBytes, room), format, blocking)
		writtenFrames += taken / (STEREO * PCM_24_BYTES)
		return taken
	}

	private companion object {
		const val HELD_FRAMES = STUDIO_RATE / 4
		const val MILLIS_PER_SECOND = 1_000
	}
}
