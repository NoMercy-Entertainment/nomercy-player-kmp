// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import platform.AVFAudio.AVAudioSessionPortBluetoothA2DP
import platform.AVFAudio.AVAudioSessionPortBuiltInSpeaker
import platform.AVFAudio.AVAudioSessionPortHDMI
import platform.AVFAudio.AVAudioSessionPortUSBAudio
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.Foundation.NSNotificationCenter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

private const val MIXER_RATE = 48_000

private fun route(
	port: String?,
	channels: Int = 8,
	isSpatial: Boolean = false,
): AppleRoute = AppleRoute(port, "a receiver", isSpatial, channels, MIXER_RATE)

private fun hostOn(route: AppleRoute): AppleDeviceHost = AppleDeviceHost(FakeAppleSystem(route = route))

class AppleSoundOutputTest {
	@Test
	fun theRouteSaysHowManyChannelsAndWhichRatePlay() {
		val output: SoundOutputFacts = hostOn(route(AVAudioSessionPortHDMI)).soundOutput()

		assertEquals(SoundOutputType.HDMI, output.type)
		assertEquals(8, assertIs<HostAnswer.Known<Int>>(output.maxChannels).value)
		assertEquals(MIXER_RATE, assertIs<HostAnswer.Known<Int>>(output.mixerRateHz).value)
	}

	@Test
	fun aStereoMixOnASurroundOutputIsToldApart() {
		val output: SoundOutputFacts = hostOn(route(AVAudioSessionPortHDMI).copy(mixChannels = 2)).soundOutput()

		assertEquals(2, assertIs<HostAnswer.Known<Int>>(output.mixChannels).value)
		assertEquals(8, assertIs<HostAnswer.Known<Int>>(output.maxChannels).value)
	}

	@Test
	fun everyPortHasItsKind() {
		val kinds: List<SoundOutputType> =
			listOf(
				AVAudioSessionPortBuiltInSpeaker,
				AVAudioSessionPortUSBAudio,
				AVAudioSessionPortBluetoothA2DP,
				"a port of a later system",
				null,
			).map { port -> hostOn(route(port)).soundOutput().type }

		assertEquals(
			listOf(
				SoundOutputType.SPEAKER,
				SoundOutputType.USB,
				SoundOutputType.BLUETOOTH,
				SoundOutputType.UNKNOWN,
				SoundOutputType.UNKNOWN,
			),
			kinds,
		)
	}

	@Test
	fun whatAppleDoesNotTellIsNotKnown() {
		val output: SoundOutputFacts = hostOn(route(AVAudioSessionPortHDMI, channels = 0)).soundOutput()

		assertIs<HostAnswer.NotKnown>(output.maxChannels)
		assertIs<HostAnswer.NotKnown>(output.passthrough)
		assertIs<HostAnswer.NotKnown>(output.spatialChannels)
		assertIs<HostAnswer.NotKnown>(output.bitPerfectRatesHz)
	}

	// The system then turns more channels into spatial sound, and does not say how many.
	@Test
	fun withSpatialAudioOnTheMostChannelsAreNotKnown() {
		val output: SoundOutputFacts =
			hostOn(route(AVAudioSessionPortBluetoothA2DP, channels = 2, isSpatial = true)).soundOutput()

		assertIs<HostAnswer.NotKnown>(output.maxChannels)
	}

	@Test
	fun theOutputIsNamedByItsRoute() {
		assertEquals("a receiver", hostOn(route(AVAudioSessionPortHDMI)).outputNames().sound)
	}

	@OptIn(ExperimentalCoroutinesApi::class)
	@Test
	fun anotherRouteAsksAgain() =
		runTest {
			val system = FakeAppleSystem(route = route(AVAudioSessionPortHDMI))
			val host = AppleDeviceHost(system)
			assertIs<HostAnswer.NotKnown>(host.soundOutput().passthrough)
			val asked = async(UnconfinedTestDispatcher(testScheduler)) { host.changes().first() }
			// An answer given before the route moved proves nothing about the move.
			assertFalse(asked.isCompleted, "asked again before any route changed")

			system.route = route(AVAudioSessionPortBluetoothA2DP, channels = 2)
			NSNotificationCenter.defaultCenter.postNotificationName(AVAudioSessionRouteChangeNotification, null)

			asked.await()
			val changed = host.soundOutput()
			assertEquals(SoundOutputType.BLUETOOTH, changed.type)
			assertIs<HostAnswer.NotKnown>(changed.passthrough)
		}
}
