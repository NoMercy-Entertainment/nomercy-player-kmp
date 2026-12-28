// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.Flow
import tv.nomercy.player.core.ports.AudioCapabilitiesSource
import tv.nomercy.player.core.ports.SystemAudioCapabilitiesSource

/** Everything Android says about this device. */
internal class AndroidDeviceHost(
	private val context: Context,
	/** A source remembers its first answer, so every reading gets a new one. */
	private val newSink: () -> AudioCapabilitiesSource = { SystemAudioCapabilitiesSource(context) },
) : DeviceHost {
	private val containers = AndroidContainers()
	private val screen = AndroidScreen(context.getSystemService(DisplayManager::class.java))
	private val restrictions = AndroidRestrictions(context)
	private val isTv: Boolean = AndroidCapabilities(context).formFactor == FormFactor.Tv

	override val name: String = Build.FINGERPRINT
	override val needsDecoderChip: Boolean = true
	override val videoDecoders: VideoDecoderHost = AndroidVideoDecoders()
	override val soundDecoders: SoundDecoderHost = AndroidSoundDecoders()

	override fun containers(): HostAnswer<List<SourceContainer>> = containers.containers()

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> = containers.reads(container, video, sound)

	override fun screen(): ScreenFacts = screen.facts()

	override fun soundOutput(): SoundOutputFacts =
		AndroidSoundOutput(context.getSystemService(AudioManager::class.java), newSink(), isTv).facts()

	override fun strains(): Set<DeviceStrain> = restrictions.strains()

	override fun restrictions(): List<Restriction> = restrictions.restrictions()

	override fun changes(): Flow<Unit> = AndroidDeviceChanges(context, newSink).changes()
}
