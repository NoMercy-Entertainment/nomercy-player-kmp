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

import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.PlaybackCapabilities
import tv.nomercy.player.core.device.Verdicts
import tv.nomercy.player.core.ports.DecodeCapability
import tv.nomercy.player.core.ports.DecodeProfile
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.QualityMode

internal interface QualityLevelMethods {
	/** The quality levels this device can play; on request also the ones it cannot. */
	fun qualityLevels(includeUnsupported: Boolean): List<QualityLevel>

	/** The selected quality level; with a choice, pin it or go back to automatic. */
	fun quality(index: Int)

	fun quality(): QualityLevel?

	fun quality(level: QualityLevel?)

	/** Who chooses the quality level; with an index, pin that level. */
	fun qualityMode(): QualityMode

	fun qualityMode(index: Int?)
}

internal interface BandwidthMethods {
	/** The measured speed of the connection in bits per second. */
	fun bandwidth(): Int

	/** The function that supplies the speed; with a function, replace it. */
	fun bandwidthEstimator(): (() -> Int)?

	fun bandwidthEstimator(fn: (() -> Int)?)
}

internal interface DeviceVerdictMethods {
	/** Whether the device decodes this kind of video or audio. */
	suspend fun canPlay(profile: DecodeProfile): DecodeCapability

	/** What this device plays, with a reason per part. */
	suspend fun capabilities(): PlaybackCapabilities

	/** One verdict per part of a source, against the connection now. */
	suspend fun judge(source: PlayableSource): Verdicts
}

/** Quality levels, the speed of the connection and what the device plays. */
internal interface QualityMethods :
	QualityLevelMethods,
	BandwidthMethods,
	DeviceVerdictMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class QualityMethodsProof(
	private val player: ComposedPlayer,
) : QualityMethods {
	override fun qualityLevels(includeUnsupported: Boolean): List<QualityLevel> = player.qualityLevels(includeUnsupported)

	override fun quality(index: Int): Unit = player.quality(index)

	override fun quality(): QualityLevel? = player.quality()

	override fun quality(level: QualityLevel?): Unit = player.quality(level)

	override fun qualityMode(): QualityMode = player.qualityMode()

	override fun qualityMode(index: Int?): Unit = player.qualityMode(index)

	override fun bandwidth(): Int = player.bandwidth()

	override fun bandwidthEstimator(): (() -> Int)? = player.bandwidthEstimator()

	override fun bandwidthEstimator(fn: (() -> Int)?): Unit = player.bandwidthEstimator(fn)

	override suspend fun canPlay(profile: DecodeProfile): DecodeCapability = player.canPlay(profile)

	override suspend fun capabilities(): PlaybackCapabilities = player.capabilities()

	override suspend fun judge(source: PlayableSource): Verdicts = player.judge(source)
}
