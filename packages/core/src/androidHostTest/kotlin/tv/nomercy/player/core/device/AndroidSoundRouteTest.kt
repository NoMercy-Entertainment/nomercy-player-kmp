// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaRouter
import android.media.Spatializer
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import tv.nomercy.player.core.ports.AudioOutputResult
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun output(type: Int): AudioDeviceInfo = AudioDeviceInfoBuilder.newBuilder().setType(type).build()

/** Media goes to headphones. */
@Implements(AudioManager::class, minSdk = 33)
class HeadphonesAudio : ShadowAudioManager() {
	private val headphones: AudioDeviceInfo = output(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)

	@Implementation
	override fun getAudioDevicesForAttributes(attributes: AudioAttributes): List<AudioDeviceInfo> = listOf(headphones)
}

/** Makes six channels spatial, and no more. */
@Implements(Spatializer::class, minSdk = 33)
class SixChannelSpatializer {
	private var isSpatialOn: Boolean = true

	@Implementation
	fun isAvailable(): Boolean = isSpatialOn

	@Implementation
	fun isEnabled(): Boolean = isSpatialOn

	var askedWith: AudioAttributes? = null

	@Implementation
	fun canBeSpatialized(
		attributes: AudioAttributes,
		format: AudioFormat,
	): Boolean {
		askedWith = attributes
		return format.channelCount == 6
	}
}

@RunWith(RobolectricTestRunner::class)
class AndroidSoundRouteTest {
	@Test
	@Config(sdk = [34], shadows = [StereoOutput::class])
	fun aPreferenceDoesNotClaimTheRouteBeforeTheTrackMoves() =
		runTest {
			val wired = output(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
			shadowOf(manager).setOutputDevices(listOf(wired))
			var preferred: AudioDeviceInfo? = null
			var playing: AudioDeviceInfo? = null
			val router =
				AndroidAudioRouter(context, { playing }) { device ->
					preferred = device
					AudioOutputResult.ACCEPTED
				}
			val destination = router.outputs().single()
			assertEquals(SoundOutputType.HEADPHONES, destination.kind)
			assertTrue(router.select(destination.id))
			assertEquals(wired, preferred)
			assertNull(router.current())
			playing = wired
			assertTrue(router.current()?.isInUse == true)
			assertTrue(router.outputs().single().isChosen)
			shadowOf(manager).setOutputDevices(emptyList())
			assertEquals(AudioOutputResult.GONE, router.choose(destination.id))
			assertEquals(AudioOutputResult.ACCEPTED, router.useDefault())
			assertNull(preferred)
		}

	@Test
	@Config(sdk = [31], shadows = [StereoOutput::class])
	fun wiredHeadphonesAreDistinctFromTheSpeaker() {
		assertEquals(SoundOutputType.HEADPHONES, typeOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
	}

	private val context: Context = ApplicationProvider.getApplicationContext()
	private val manager: AudioManager = context.getSystemService(AudioManager::class.java)

	@BeforeTest
	fun installADecoder() {
		InstalledDecoders.forget()
		InstalledDecoders.sound("audio/flac")
	}

	@AfterTest
	fun forgetTheDecoders() = InstalledDecoders.forget()

	private fun reasonFor(channels: Int): ReasonCode? {
		val host = AndroidDeviceHost(context, newSink = { SurroundReceiver(emptySet()) })
		return SourceJudge(host).judge(askedSource(sound = SoundFacts(SoundCodec.FLAC, channels)))[Part.SOUND_OUTPUT]?.reason
	}

	@Test
	@Config(sdk = [34], shadows = [HeadphonesAudio::class, StereoOutput::class, SixChannelSpatializer::class])
	fun surroundThatTheSystemMakesSpatialIsNotPlayedAsFewerChannels() {
		assertEquals(ReasonCode.OUTPUT_PLAYS, reasonFor(channels = 6))
		assertEquals(ReasonCode.OUTPUT_DOWNMIXED, reasonFor(channels = 8))
	}

	@Test
	@Config(sdk = [34], shadows = [HeadphonesAudio::class, StereoOutput::class, SixChannelSpatializer::class])
	fun monoSoundOfTheViewerMakesOneChannelOfStereoAndSurround() {
		assertEquals(ReasonCode.OUTPUT_PLAYS, reasonFor(channels = 2))

		Settings.System.putInt(context.contentResolver, "master_mono", 1)
		assertEquals(ReasonCode.OUTPUT_DOWNMIXED, reasonFor(channels = 2))
		assertEquals(ReasonCode.OUTPUT_DOWNMIXED, reasonFor(channels = 6))
	}

	@Test
	@Config(sdk = [34], shadows = [HeadphonesAudio::class, StereoOutput::class])
	fun aStereoTvPlaysSurroundAsFewerChannels() {
		val facts: SoundOutputFacts = AndroidSoundOutput(manager, SurroundReceiver(), isTv = true).facts()
		assertEquals(2, (facts.maxChannels as HostAnswer.Known).value)
	}

	private fun typeOf(
		vararg connected: Int,
		isBluetoothChosen: Boolean = false,
	): SoundOutputType {
		shadowOf(manager).setOutputDevices(connected.map(::output))
		val sink = SurroundReceiver(emptySet())
		return AndroidSoundOutput(manager, sink, isTv = false, isBluetoothChosen = isBluetoothChosen).facts().type
	}

	@Test
	@Config(sdk = [31], shadows = [StereoOutput::class])
	fun beforeAndroid13TheOnlyOutputThatCanPlayIsNamed() {
		val speaker: Int = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
		val earpiece: Int = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
		val headphones: Int = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP

		assertEquals(SoundOutputType.SPEAKER, typeOf(speaker, earpiece))
		assertEquals(SoundOutputType.UNKNOWN, typeOf(speaker, AudioDeviceInfo.TYPE_HDMI))
		assertEquals(SoundOutputType.SPEAKER, typeOf(speaker, headphones))
		assertEquals(SoundOutputType.BLUETOOTH, typeOf(speaker, headphones, isBluetoothChosen = true))
	}

	@Test
	@Config(sdk = [31], shadows = [StereoOutput::class])
	fun beforeAndroid13TheHostAsksWhetherBluetoothIsChosen() {
		val speakerAndHeadphones: List<Int> =
			listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
		shadowOf(manager).setOutputDevices(speakerAndHeadphones.map(::output))
		val host = AndroidDeviceHost(context, newSink = { SurroundReceiver(emptySet()) })
		assertEquals(SoundOutputType.SPEAKER, host.soundOutput().type)

		shadowOf(context.getSystemService(MediaRouter::class.java)).addBluetoothRoute()
		assertEquals(SoundOutputType.BLUETOOTH, host.soundOutput().type)
	}
}
