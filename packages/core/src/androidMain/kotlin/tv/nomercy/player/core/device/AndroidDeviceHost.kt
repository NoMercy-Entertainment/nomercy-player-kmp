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
import android.media.MediaRouter
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.Flow
import tv.nomercy.player.core.ports.AudioCapabilitiesSource
import tv.nomercy.player.core.ports.SystemAudioCapabilitiesSource

private var shared: Pair<Context, AndroidDeviceHost>? = null

/** One host per app, for the platform and for every engine. */
@Synchronized
internal fun androidDeviceHost(context: Context): AndroidDeviceHost {
	val app: Context = context.applicationContext
	shared?.takeIf { it.first === app }?.let { return it.second }
	val host = AndroidDeviceHost(app)
	shared = app to host
	return host
}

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

	override fun soundOutput(): SoundOutputFacts = currentOutput().facts()

	override fun outputNames(): OutputNames = OutputNames(screen.name(), currentOutput().name())

	internal fun currentOutput(): AndroidSoundOutput =
		AndroidSoundOutput(
			manager = context.getSystemService(AudioManager::class.java),
			sink = newSink(),
			isTv = isTv,
			isMono = Settings.System.getInt(context.contentResolver, MONO_KEY, 0) == 1,
			isBluetoothChosen = isBluetoothChosen(),
		)

	private fun isBluetoothChosen(): Boolean =
		context
			.getSystemService(MediaRouter::class.java)
			?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
			?.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH

	override fun strains(): Set<DeviceStrain> = restrictions.strains()

	override fun restrictions(): List<Restriction> = restrictions.restrictions()

	override fun changes(): Flow<Unit> = AndroidDeviceChanges(context, newSink).changes()
}
