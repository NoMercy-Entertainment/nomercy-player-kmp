// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.currentRoute
import platform.AVFAudio.maximumOutputNumberOfChannels
import platform.AVFAudio.outputNumberOfChannels
import platform.AVFAudio.sampleRate
import platform.AVFAudio.setSupportsMultichannelContent
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.eligibleForHDRPlayback
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSProcessInfoThermalState
import platform.Foundation.lowPowerModeEnabled
import platform.Foundation.thermalState
import platform.VideoToolbox.VTIsHardwareDecodeSupported
import platform.posix.uname
import platform.posix.utsname

/** The questions about pictures and files that AVFoundation and VideoToolbox answer. */
internal interface AppleSystem {
	/** The machine and the system version; the answers below can change with either. */
	fun identity(): String

	fun plays(mimeType: String): Boolean

	fun containerTypes(): List<String>

	fun decodesInHardware(codecType: UInt): Boolean

	fun isEligibleForHdr(): Boolean

	fun soundRoute(): AppleRoute

	fun isHot(): Boolean

	fun isSavingPower(): Boolean
}

@OptIn(ExperimentalForeignApi::class)
internal object AppleSystemCalls : AppleSystem {
	override fun identity(): String =
		memScoped {
			val info: utsname = alloc<utsname>()
			uname(info.ptr)
			"${info.machine.toKString()} ${NSProcessInfo.processInfo.operatingSystemVersionString}"
		}

	override fun plays(mimeType: String): Boolean = AVURLAsset.isPlayableExtendedMIMEType(mimeType)

	override fun containerTypes(): List<String> = AVURLAsset.audiovisualMIMETypes().filterIsInstance<String>()

	override fun decodesInHardware(codecType: UInt): Boolean = VTIsHardwareDecodeSupported(codecType)

	override fun isEligibleForHdr(): Boolean = AVPlayer.eligibleForHDRPlayback

	// The system gives a stereo output until the app says that it has more.
	private val multichannel: Lazy<Boolean> =
		lazy { AVAudioSession.sharedInstance().setSupportsMultichannelContent(true, null) }

	override fun isHot(): Boolean =
		NSProcessInfo.processInfo.thermalState >= NSProcessInfoThermalState.NSProcessInfoThermalStateSerious

	override fun isSavingPower(): Boolean = NSProcessInfo.processInfo.lowPowerModeEnabled

	override fun soundRoute(): AppleRoute {
		multichannel.value
		val session: AVAudioSession = AVAudioSession.sharedInstance()
		val port: AVAudioSessionPortDescription? =
			session.currentRoute.outputs
				.filterIsInstance<AVAudioSessionPortDescription>()
				.firstOrNull()
		return AppleRoute(
			port = port?.portType,
			name = port?.portName,
			isSpatial = port?.spatialAudioEnabled == true,
			maxChannels = session.maximumOutputNumberOfChannels.toInt(),
			sampleRateHz = session.sampleRate.toInt(),
			mixChannels = session.outputNumberOfChannels.toInt(),
		)
	}
}
