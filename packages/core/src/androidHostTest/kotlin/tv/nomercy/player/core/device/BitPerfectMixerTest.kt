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
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class])
class BitPerfectMixerTest {
	private val manager: AudioManager =
		ApplicationProvider.getApplicationContext<Context>().getSystemService(AudioManager::class.java)
	private val system: UsbConverterAudioManager = Shadow.extract(manager)
	private val music: AudioAttributes =
		AudioAttributes
			.Builder()
			.setUsage(AudioAttributes.USAGE_MEDIA)
			.setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
			.build()
	private val converter: AudioDeviceInfo = manager.getAudioDevicesForAttributes(music).first()
	private val failures: MutableList<RuntimeException> = mutableListOf()
	private val mixer = BitPerfectMixer(manager, music) { failures += it }

	private fun track(
		rate: Int = 96_000,
		encoding: Int = AudioFormat.ENCODING_PCM_24BIT_PACKED,
	): AudioFormat =
		AudioFormat
			.Builder()
			.setEncoding(encoding)
			.setSampleRate(rate)
			.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
			.build()

	private val studio = PcmFormat(bitDepth = 24, sampleRateHz = 96_000, channels = 2)

	@Test
	fun theExactFormatIsAskedForAndReadBackFromTheSystem() {
		assertEquals(BitPerfectRoute(SoundOutputType.USB, setOf(studio), granted = null), mixer.route(converter))

		assertTrue(mixer.request(converter, track()))

		assertEquals(BitPerfectRoute(SoundOutputType.USB, setOf(studio), granted = studio), mixer.route(converter))
		assertEquals(music, system.askedWith)
	}

	@Test
	fun aFormatTheConverterDoesNotTakeIsNeverAskedFor() {
		assertFalse(mixer.request(converter, track(rate = 48_000)))
		assertFalse(mixer.request(converter, track(encoding = AudioFormat.ENCODING_PCM_16BIT)))
		assertNull(system.askedWith)
	}

	@Test
	fun givingBackLeavesNothingForTheNextSound() {
		mixer.request(converter, track())
		mixer.giveBack()
		mixer.giveBack()

		assertNull(mixer.route(converter).granted)
		assertEquals(1, system.givenBack)
	}

	@Test
	fun aNewFormatThatIsNotTakenGivesTheOldOneBack() {
		mixer.request(converter, track())
		mixer.request(converter, track(rate = 48_000))

		assertNull(mixer.route(converter).granted)
	}

	@Test
	fun aRequestTheSystemRefusesIsNotGrantedAndAnErrorIsReported() {
		system.isRefusing = true
		assertFalse(mixer.request(converter, track()))
		assertEquals(emptyList(), failures)

		system.failure = SecurityException("no permission")
		assertFalse(mixer.request(converter, track()))
		assertEquals(listOf<RuntimeException?>(system.failure), failures.toList())
	}

	@Test
	fun anotherOutputIsNamedAndTakesNothing() {
		val speaker: AudioDeviceInfo =
			AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
		assertEquals(BitPerfectRoute(SoundOutputType.SPEAKER, emptySet(), granted = null), mixer.route(speaker))
		assertEquals(BitPerfectRoute(SoundOutputType.UNKNOWN, emptySet(), granted = null), mixer.route(device = null))
	}
}
