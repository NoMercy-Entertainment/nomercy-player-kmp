// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.nomercy.player.core.ports.AudioCapabilitiesSource
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidOutputTest {
	/** A receiver that takes E-AC-3 up to 5.1. */
	private class Receiver : AudioCapabilitiesSource {
		override fun supportsEncoding(encoding: Int): Boolean = false

		override fun maxChannelCount(): Int = 6

		override fun takesUntouched(format: Format): Boolean =
			format.sampleMimeType == MimeTypes.AUDIO_E_AC3 && format.channelCount <= 6

		override fun listen(onChanged: () -> Unit) = Unit

		override fun stopListening() = Unit
	}

	private val context: Context = ApplicationProvider.getApplicationContext()

	private fun passthroughOf(isTv: Boolean): Map<SoundCodec, HostAnswer<Int>> {
		val manager: AudioManager = context.getSystemService(AudioManager::class.java)
		val formats = AndroidSoundOutput(manager, Receiver(), isTv).facts().passthrough
		return (formats as HostAnswer.Known).value.associate { format -> format.codec to format.maxChannels }
	}

	@Test
	@Config(sdk = [34])
	fun aTvPassesOnOnlyWhatTheReceiverTakesAndAPhoneNothing() {
		val onTv: Map<SoundCodec, HostAnswer<Int>> = passthroughOf(isTv = true)

		assertEquals(setOf(SoundCodec.EAC3), onTv.keys)
		assertEquals(6, (onTv[SoundCodec.EAC3] as HostAnswer.Known).value)
		assertEquals(emptyMap(), passthroughOf(isTv = false))
	}

	@Test
	@Config(sdk = [34])
	fun onlySevereHeatAndPowerSavingAreStrains() {
		val power = shadowOf(context.getSystemService(PowerManager::class.java))
		power.setCurrentThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
		assertEquals(emptySet(), AndroidRestrictions(context).strains())

		power.setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)
		power.setIsPowerSaveMode(true)
		assertEquals(setOf(DeviceStrain.HEAT, DeviceStrain.POWER), AndroidRestrictions(context).strains())
	}

	@Test
	@Config(sdk = [31])
	fun surroundTurnedOffNamesEveryEncodedSoundAndAutomaticNone() {
		assertEquals(emptyList(), AndroidRestrictions(context).restrictions())

		Settings.Global.putInt(context.contentResolver, "encoded_surround_output", 1)
		val held: List<Restriction> = AndroidRestrictions(context).restrictions()
		assertEquals(EncodedSound.entries.map(EncodedSound::codec), held.map(Restriction::soundCodec))
		assertEquals(setOf(ReasonCode.TURNED_OFF_BY_USER), held.map(Restriction::reason).toSet())
	}

	@Test
	@Config(sdk = [34])
	fun aCallOwnsTheSoundOutput() {
		context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_CALL

		val reasons: List<ReasonCode> = AndroidRestrictions(context).restrictions().map(Restriction::reason)
		assertEquals(listOf(ReasonCode.OUTPUT_IN_USE), reasons)
	}
}
