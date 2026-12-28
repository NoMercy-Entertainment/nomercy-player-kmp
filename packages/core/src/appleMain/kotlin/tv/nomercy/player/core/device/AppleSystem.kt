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
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.eligibleForHDRPlayback
import platform.Foundation.NSProcessInfo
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
}
