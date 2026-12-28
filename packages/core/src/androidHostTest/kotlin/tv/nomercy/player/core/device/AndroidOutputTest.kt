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
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidOutputTest {
	private val context: Context = ApplicationProvider.getApplicationContext()

	@BeforeTest
	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	private fun passthroughOf(isTv: Boolean): Map<SoundCodec, HostAnswer<Int>> {
		val manager: AudioManager = context.getSystemService(AudioManager::class.java)
		val formats = AndroidSoundOutput(manager, SurroundReceiver(), isTv).facts().passthrough
		return (formats as HostAnswer.Known).value.associate { format -> format.codec to format.maxChannels }
	}

	@Test
	@Config(sdk = [34])
	fun aTvAndAPhonePassOnOnlyWhatTheReceiverTakes() {
		val onTv: Map<SoundCodec, HostAnswer<Int>> = passthroughOf(isTv = true)

		assertEquals(setOf(SoundCodec.EAC3), onTv.keys)
		assertEquals(6, (onTv[SoundCodec.EAC3] as HostAnswer.Known).value)
		assertEquals(onTv, passthroughOf(isTv = false))
	}

	private fun reasonsFor(
		codec: SoundCodec,
		channels: Int,
	): Pair<ReasonCode, ReasonCode> {
		val manager: AudioManager = context.getSystemService(AudioManager::class.java)
		val takesAll = SurroundReceiver(EncodedSound.entries.mapTo(mutableSetOf(), EncodedSound::mime))
		val output: SoundOutputFacts = AndroidSoundOutput(manager, takesAll, isTv = true).facts()
		val verdicts = SoundJudge(AndroidSoundDecoders(), output, PlaybackWishes()).judge(SoundFacts(codec, channels))
		return verdicts.decoder.reason to verdicts.output.reason
	}

	@Test
	@Config(sdk = [34])
	fun monoAndStereoAreDecodedAlsoWhenTheReceiverTakesThem() {
		val decodedInStereo = listOf(EncodedSound.AC3, EncodedSound.EAC3, EncodedSound.DTS, EncodedSound.AC4)
		decodedInStereo.forEach { sound -> InstalledDecoders.sound(sound.mime) }

		val decoded = ReasonCode.SYSTEM_SAYS_SMOOTH to ReasonCode.OUTPUT_PLAYS
		decodedInStereo.forEach { sound ->
			assertEquals(decoded, reasonsFor(sound.codec, channels = 1), sound.name)
			assertEquals(decoded, reasonsFor(sound.codec, channels = 2), sound.name)
			assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, reasonsFor(sound.codec, channels = 6).second, sound.name)
		}
	}

	@Test
	@Config(sdk = [34])
	fun stereoWithoutADecoderIsRefusedWhileSurroundStillPassesOn() {
		assertEquals(
			ReasonCode.SOUND_CODEC_MISSING to ReasonCode.SOUND_COMBINATION_UNSUPPORTED,
			reasonsFor(SoundCodec.AC3, channels = 2),
		)
		assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, reasonsFor(SoundCodec.AC3, channels = 6).second)
		assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, reasonsFor(SoundCodec.TRUEHD, channels = 2).second)
	}

	@Test
	@Config(sdk = [34])
	fun stereoWithObjectsPassesOnWhenTheReceiverTakesObjects() {
		val manager: AudioManager = context.getSystemService(AudioManager::class.java)
		val receiver = SurroundReceiver(setOf(MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC))
		val output: SoundOutputFacts = AndroidSoundOutput(manager, receiver, isTv = true).facts()
		val judge = SoundJudge(AndroidSoundDecoders(), output, PlaybackWishes())

		val objects = SoundFacts(SoundCodec.EAC3, channels = 2, version = "joc")
		assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, judge.judge(objects).output.reason)
		assertEquals(
			ReasonCode.SOUND_COMBINATION_UNSUPPORTED,
			judge.judge(objects.copy(version = null)).output.reason,
		)
	}

	private fun reasonWithSurroundOff(
		track: SoundFacts,
		type: SoundOutputType,
	): ReasonCode? {
		Settings.Global.putInt(context.contentResolver, "encoded_surround_output", 1)
		val device: DeviceHost = AndroidDeviceHost(context, newSink = { SurroundReceiver(emptySet()) })
		val host: DeviceHost =
			object : DeviceHost by device {
				override fun soundOutput(): SoundOutputFacts = device.soundOutput().copy(type = type)
			}
		return SourceJudge(host).judge(askedSource(sound = track))[Part.SOUND_OUTPUT]?.reason
	}

	@Test
	@Config(sdk = [31])
	fun surroundTurnedOffIsOnlyTheReasonWhenTurningItOnHelps() {
		val surround = SoundFacts(SoundCodec.EAC3, channels = 6)
		val stereo = SoundFacts(SoundCodec.EAC3, channels = 2)
		val hdmi = SoundOutputType.HDMI

		assertEquals(ReasonCode.TURNED_OFF_BY_USER, reasonWithSurroundOff(surround, hdmi))
		assertEquals(ReasonCode.TURNED_OFF_BY_USER, reasonWithSurroundOff(stereo.copy(version = "joc"), hdmi))
		assertEquals(
			ReasonCode.TURNED_OFF_BY_USER,
			reasonWithSurroundOff(stereo.copy(codec = SoundCodec.TRUEHD), hdmi),
		)
		assertEquals(ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED, reasonWithSurroundOff(stereo, hdmi))
		assertEquals(
			ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED,
			reasonWithSurroundOff(surround, SoundOutputType.SPEAKER),
		)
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

	@Test
	@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class])
	fun onlyRatesOfAFormatThatIsSentUnmixedAreNamed() {
		val manager: AudioManager = context.getSystemService(AudioManager::class.java)
		(shadowOf(manager) as UsbConverterAudioManager).hasFloatWay = true

		val output: SoundOutputFacts = AndroidSoundOutput(manager, SurroundReceiver(), isTv = false).facts()

		assertEquals(setOf(96_000), (output.bitPerfectRatesHz as HostAnswer.Known).value)
	}
}
