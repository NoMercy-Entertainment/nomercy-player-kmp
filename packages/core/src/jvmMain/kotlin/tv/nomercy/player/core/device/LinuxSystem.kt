// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference

/**
 * Asks VA-API what the graphics chip decodes. The screen belongs to the compositor and the sound output to
 * the sound server; the player has no client for either, so both stay not known.
 */
internal object LinuxSystem : DesktopSystem {
	override fun chip(): Map<VideoCodec, Boolean>? {
		val libc: NativeLibrary = NativeLibrary.getInstance(Platform.C_LIBRARY_NAME)
		val node: Int = libc.getFunction("open").invokeInt(arrayOf<Any>(RENDER_NODE, READ_WRITE))
		if (node < 0) return null
		return try {
			decodedProfiles(node)?.let(::vaCodecsOf)
		} finally {
			libc.getFunction("close").invokeInt(arrayOf(node))
		}
	}

	override fun screen(): DesktopScreen? = null

	override fun soundOutput(): DesktopSoundOutput? = null
}

/** The codecs VA-API has a profile number for, and whether the chip decodes one of them. */
internal fun vaCodecsOf(profiles: Set<Int>): Map<VideoCodec, Boolean> =
	VA_PROFILES.mapValues { (_, wanted) -> wanted.any { it in profiles } }

private fun decodedProfiles(node: Int): Set<Int>? {
	val va: NativeLibrary = NativeLibrary.getInstance("libva.so.2")
	val display: Pointer =
		NativeLibrary.getInstance("libva-drm.so.2").getFunction("vaGetDisplayDRM").invokePointer(arrayOf(node))
			?: return null
	val started: Int =
		va.getFunction("vaInitialize").invokeInt(arrayOf(display, IntByReference(), IntByReference()))
	if (started != 0) return null
	return try {
		va.listedProfiles(display).filter { va.decodes(display, it) }.toSet()
	} finally {
		va.getFunction("vaTerminate").invokeInt(arrayOf(display))
	}
}

private fun NativeLibrary.listedProfiles(display: Pointer): List<Int> {
	val most: Int = getFunction("vaMaxNumProfiles").invokeInt(arrayOf(display))
	val profiles = IntArray(most.coerceAtLeast(0))
	val count = IntByReference()
	val status: Int = getFunction("vaQueryConfigProfiles").invokeInt(arrayOf(display, profiles, count))
	return if (status == 0) profiles.take(count.value) else emptyList()
}

// A listed profile may be for encoding only; decoding is the VLD entrypoint.
private fun NativeLibrary.decodes(
	display: Pointer,
	profile: Int,
): Boolean {
	val most: Int = getFunction("vaMaxNumEntrypoints").invokeInt(arrayOf(display))
	val entrypoints = IntArray(most.coerceAtLeast(0))
	val count = IntByReference()
	val status: Int =
		getFunction("vaQueryConfigEntrypoints").invokeInt(arrayOf(display, profile, entrypoints, count))
	return status == 0 && ENTRYPOINT_VLD in entrypoints.take(count.value)
}

// VAProfile numbers from va.h.
private val VA_PROFILES: Map<VideoCodec, Set<Int>> =
	mapOf(
		VideoCodec.MPEG2 to setOf(0, 1),
		VideoCodec.H264 to setOf(6, 7, 13),
		VideoCodec.VC1 to setOf(8, 9, 10),
		VideoCodec.VP8 to setOf(14),
		VideoCodec.H265 to setOf(17, 18),
		VideoCodec.VP9 to setOf(19, 21),
		VideoCodec.AV1 to setOf(32),
	)

private const val RENDER_NODE: String = "/dev/dri/renderD128"
private const val READ_WRITE: Int = 2
private const val ENTRYPOINT_VLD: Int = 1
