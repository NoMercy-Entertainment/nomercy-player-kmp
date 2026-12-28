// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** The stored form of the surround setting; the platform has a call to read it since Android 12L. */
internal const val SURROUND_KEY: String = "encoded_surround_output"

/** The stored form of the mono sound setting; the platform has no call to read it. */
internal const val MONO_KEY: String = "master_mono"

/** What holds this device back at this moment. */
internal class AndroidRestrictions(
	private val context: Context,
) {
	private val audio: AudioManager? = context.getSystemService(AudioManager::class.java)
	private val power: PowerManager? = context.getSystemService(PowerManager::class.java)
	private val activities: ActivityManager? = context.getSystemService(ActivityManager::class.java)

	fun strains(): Set<DeviceStrain> =
		buildSet {
			val heat: Int = power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
			if (heat >= PowerManager.THERMAL_STATUS_SEVERE) add(DeviceStrain.HEAT)
			if (power?.isPowerSaveMode == true) add(DeviceStrain.POWER)
			val memory = ActivityManager.MemoryInfo()
			activities?.getMemoryInfo(memory)
			if (memory.lowMemory) add(DeviceStrain.MEMORY)
		}

	fun restrictions(): List<Restriction> = listOfNotNull(callRestriction()) + surroundRestrictions()

	private fun callRestriction(): Restriction? =
		Restriction(
			part = Part.SOUND_OUTPUT,
			reason = ReasonCode.OUTPUT_IN_USE,
			property = PropertyName.OUTPUT_OWNER,
			source = factOf("player"),
			device = factOf("call"),
		).takeIf { audio?.mode in CALL_MODES }

	private fun surroundRestrictions(): List<Restriction> =
		EncodedSound.entries.filter(::isTurnedOff).map { sound ->
			Restriction(
				part = Part.SOUND_OUTPUT,
				reason = ReasonCode.TURNED_OFF_BY_USER,
				property = PropertyName.SURROUND_SETTING,
				source = factOf(SURROUND_CHANNELS),
				device = factOf(STEREO_CHANNELS),
				soundCodec = sound.codec,
				untouched = sound.untouched,
			)
		}

	private fun isTurnedOff(sound: EncodedSound): Boolean {
		val manager: AudioManager = audio ?: return false
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return storedMode(context.contentResolver) == NEVER
		return when (manager.encodedSurroundMode) {
			AudioManager.ENCODED_SURROUND_OUTPUT_NEVER -> true
			AudioManager.ENCODED_SURROUND_OUTPUT_MANUAL -> !manager.isSurroundFormatEnabled(sound.encoding)
			else -> false
		}
	}

	private fun storedMode(resolver: ContentResolver): Int = Settings.Global.getInt(resolver, SURROUND_KEY, AUTOMATIC)

	private companion object {
		val CALL_MODES: Set<Int?> = setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)

		const val AUTOMATIC = 0
		const val NEVER = 1

		const val SURROUND_CHANNELS = 6
		const val STEREO_CHANNELS = 2
	}
}
