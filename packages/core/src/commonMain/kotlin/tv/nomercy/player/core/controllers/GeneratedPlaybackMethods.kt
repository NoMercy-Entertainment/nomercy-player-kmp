// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.events.TimeState
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.player.PlayerState
import tv.nomercy.player.core.player.VolumeState
import tv.nomercy.player.core.ports.TimeRange

/** The initial relative seek distance in seconds when setup omits a valid step. */
public const val SKIP_SECONDS: Double = 10.0

/** Volume up and down move this many points without a step. */
public const val VOLUME_STEP: Int = 5

/** A crossfade a person starts without a length takes this many seconds. */
public const val CROSSFADE_SECONDS: Double = 3.0

internal interface TransportMethods {
	/** Start or resume playback. */
	suspend fun play(opts: ActionOptions)

	/** Pause playback. */
	suspend fun pause(opts: ActionOptions)

	/** Stop playback and release the source. */
	suspend fun stop(opts: ActionOptions)

	/** Pause when playing, play when not. */
	suspend fun togglePlayback(opts: ActionOptions)

	/** Go to the start and play. */
	suspend fun restart(opts: ActionOptions)

	/** Read the step in seconds or set it. Only positive finite numbers are accepted. */
	fun seekStep(): Double

	fun seekStep(seconds: Double)

	/** Seek back by the given seconds or seekStep(). */
	suspend fun rewind(
		seconds: Double,
		opts: ActionOptions,
	)

	/** Seek ahead by the given seconds or seekStep(). */
	suspend fun forward(
		seconds: Double,
		opts: ActionOptions,
	)
}

internal interface TimeMethods {
	/** The position in seconds; with a value, seek to it. */
	fun time(): Double

	suspend fun time(
		seconds: Double,
		opts: ActionOptions,
	)

	/** The length of the item in seconds, 0 while unknown. */
	fun duration(): Double

	/** Position, duration, buffered, remaining and percentage in one reading. */
	fun timeData(): TimeState

	/** The position in seconds that the buffered data reaches. */
	fun buffered(): Double

	/** Every stretch of the item that is buffered. */
	fun bufferedRanges(): List<TimeRange>

	/** Every stretch of the item that a seek can go to. */
	fun seekable(): List<TimeRange>

	/** Seek to a share of the duration, 0 to 100. */
	suspend fun seekByPercentage(
		percent: Double,
		opts: ActionOptions,
	)
}

internal interface RateMethods {
	/** The playback speed; with a value, set it. */
	fun playbackRate(): Double

	suspend fun playbackRate(
		rate: Double,
		opts: ActionOptions,
	)

	/** The speeds that a speed menu offers. */
	fun playbackRates(): List<Double>
}

internal interface VolumeMethods {
	/** The level from 0 to 100, 0 while muted; with a value, set it. */
	fun volume(): Int

	suspend fun volume(
		level: Int,
		opts: ActionOptions,
	)

	/** Silence the output and keep the level. */
	suspend fun mute(opts: ActionOptions)

	/** Give the output its level back. */
	suspend fun unmute(opts: ActionOptions)

	/** Mute when audible, unmute when muted. */
	suspend fun toggleMute(opts: ActionOptions)

	/** Raise the level by a step. */
	suspend fun volumeUp(
		step: Int,
		opts: ActionOptions,
	)

	/** Lower the level by a step. */
	suspend fun volumeDown(
		step: Int,
		opts: ActionOptions,
	)
}

internal interface StateMethods {
	/** Where the player is in its life. */
	fun phase(): PlayerPhase

	/** Whether it plays, pauses, stands still or waits. */
	fun playState(): PlayState

	/** Whether the output is muted. */
	fun volumeState(): VolumeState

	/** Every state field in one reading. */
	fun state(): PlayerState
}

/** Play, pause, stop, seek, position, duration, rate, volume, mute and state. */
internal interface PlaybackMethods :
	TransportMethods,
	TimeMethods,
	RateMethods,
	VolumeMethods,
	StateMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class PlaybackMethodsProof(
	private val player: ComposedPlayer,
) : PlaybackMethods {
	override suspend fun play(opts: ActionOptions): Unit = player.play(opts)

	override suspend fun pause(opts: ActionOptions): Unit = player.pause(opts)

	override suspend fun stop(opts: ActionOptions): Unit = player.stop(opts)

	override suspend fun togglePlayback(opts: ActionOptions): Unit = player.togglePlayback(opts)

	override suspend fun restart(opts: ActionOptions): Unit = player.restart(opts)

	override fun seekStep(): Double = player.seekStep()

	override fun seekStep(seconds: Double): Unit = player.seekStep(seconds)

	override suspend fun rewind(
		seconds: Double,
		opts: ActionOptions,
	): Unit = player.rewind(seconds, opts)

	override suspend fun forward(
		seconds: Double,
		opts: ActionOptions,
	): Unit = player.forward(seconds, opts)

	override fun time(): Double = player.time()

	override suspend fun time(
		seconds: Double,
		opts: ActionOptions,
	): Unit = player.time(seconds, opts)

	override fun duration(): Double = player.duration()

	override fun timeData(): TimeState = player.timeData()

	override fun buffered(): Double = player.buffered()

	override fun bufferedRanges(): List<TimeRange> = player.bufferedRanges()

	override fun seekable(): List<TimeRange> = player.seekable()

	override suspend fun seekByPercentage(
		percent: Double,
		opts: ActionOptions,
	): Unit = player.seekByPercentage(percent, opts)

	override fun playbackRate(): Double = player.playbackRate()

	override suspend fun playbackRate(
		rate: Double,
		opts: ActionOptions,
	): Unit = player.playbackRate(rate, opts)

	override fun playbackRates(): List<Double> = player.playbackRates()

	override fun volume(): Int = player.volume()

	override suspend fun volume(
		level: Int,
		opts: ActionOptions,
	): Unit = player.volume(level, opts)

	override suspend fun mute(opts: ActionOptions): Unit = player.mute(opts)

	override suspend fun unmute(opts: ActionOptions): Unit = player.unmute(opts)

	override suspend fun toggleMute(opts: ActionOptions): Unit = player.toggleMute(opts)

	override suspend fun volumeUp(
		step: Int,
		opts: ActionOptions,
	): Unit = player.volumeUp(step, opts)

	override suspend fun volumeDown(
		step: Int,
		opts: ActionOptions,
	): Unit = player.volumeDown(step, opts)

	override fun phase(): PlayerPhase = player.phase()

	override fun playState(): PlayState = player.playState()

	override fun volumeState(): VolumeState = player.volumeState()

	override fun state(): PlayerState = player.state()
}
