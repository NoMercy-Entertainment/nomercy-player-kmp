// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy

private const val MILLIS_PER_SECOND = 1_000L
private const val DECLARED_FRAME_RATE = 24f

/** An ExoPlayer that plays a healthy film of 24 frames per second. A test breaks one thing. */
@OptIn(UnstableApi::class)
internal class PlayingEngine : WatchedEngine {
	override var isAlone: Boolean = true
	override var countsFrames: Boolean = true

	var isPlaying: Boolean = true
	var state: Int = Player.STATE_READY
	var isLoading: Boolean = false
	var speed: Float = 1f
	var view: Size = Size(1920, 1080)
	var framesPerSecond: Int = 24
	var fedPerSecond: Int = 24
	var droppedPerSecond: Int = 0
	var soundPerSecond: Int = 40
	var isStandingStill: Boolean = false

	/** How often somebody looked at this player. */
	var looks: Int = 0
		private set

	private var positionMs: Long = 0
	private val picture = DecoderCounters()
	private val sound = DecoderCounters()

	fun playOneSecond() {
		if (isStandingStill) return
		positionMs += MILLIS_PER_SECOND
		picture.queuedInputBufferCount += fedPerSecond
		picture.renderedOutputBufferCount += framesPerSecond
		picture.droppedBufferCount += droppedPerSecond
		sound.renderedOutputBufferCount += soundPerSecond
	}

	override val player: ExoPlayer =
		ExoPlayer::class.java.cast(
			Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, _ ->
				answerTo(method.name)
			},
		)

	private fun answerTo(question: String): Any =
		when (question) {
			"getPlayWhenReady" -> isPlaying
			"getPlaybackState" -> state
			"isLoading" -> isLoading
			"getCurrentPosition" -> positionMs.also { looks += 1 }
			"getTotalBufferedDuration" -> 20 * MILLIS_PER_SECOND
			"getVideoDecoderCounters" -> picture
			"getAudioDecoderCounters" -> sound
			"getVideoFormat" -> Format.Builder().setFrameRate(DECLARED_FRAME_RATE).build()
			"getPlaybackSuppressionReason" -> Player.PLAYBACK_SUPPRESSION_REASON_NONE
			"getPlaybackParameters" -> PlaybackParameters(speed)
			"getSurfaceSize" -> view
			else -> error("the watch asked for $question")
		}
}
