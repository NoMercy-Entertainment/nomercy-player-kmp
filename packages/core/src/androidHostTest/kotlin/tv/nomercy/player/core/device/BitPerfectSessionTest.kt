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
import android.media.AudioTrack
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class])
class BitPerfectSessionTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val system: UsbConverterAudioManager = Shadow.extract(context.getSystemService(AudioManager::class.java))
	private val session = BitPerfectSession(context) { throw it }
	private var isEqualized = false
	private val sound: EngineSound = session.newEngine { isEqualized }

	private fun track(encoding: Int = AudioFormat.ENCODING_PCM_24BIT_PACKED): AudioTrack =
		AudioTrack
			.Builder()
			.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
			.setAudioFormat(
				AudioFormat
					.Builder()
					.setEncoding(encoding)
					.setSampleRate(96_000)
					.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
					.build(),
			).setBufferSizeInBytes(9_600)
			.build()

	private fun playStudioFile() {
		session.heard(sound)
		sound.file(bitDepth = 24)
		sound.decoded(PcmFormat(bitDepth = 32, sampleRateHz = 96_000, channels = 2, isFloat = true))
		sound.built(track())
		sound.fadedIn()
	}

	private val reason: BitPerfectReason get() = session.state.value.reason

	@Test
	fun aStudioFileIsActiveAndEachChangeOfItsSoundEndsThatWithItsReason() {
		assertEquals(BitPerfectReason.NOTHING_PLAYS, reason)
		playStudioFile()
		assertEquals(BitPerfectReason.ACTIVE, reason)

		sound.volume(0.5f)
		assertEquals(BitPerfectReason.SOFTWARE_GAIN, reason)
		sound.volume(1f)
		session.fading(true)
		assertEquals(BitPerfectReason.CROSSFADE, reason)
		session.fading(false)
		sound.normalSpeed(false)
		assertEquals(BitPerfectReason.SPEED, reason)
		sound.normalSpeed(true)
		isEqualized = true
		sound.judgeAgain()
		assertEquals(BitPerfectReason.EFFECTS, reason)
		assertEquals(false, sound.isHighResolution)
		isEqualized = false
		sound.judgeAgain()
		assertEquals(BitPerfectReason.ACTIVE, reason)
		assertEquals(0, system.givenBack)
	}

	@Test
	fun aChangeOfTheSystemsMixerIsAnsweredAtOnceUntilThePlayerIsGone() {
		playStudioFile()
		system.takeBack()
		assertEquals(1, system.requests)

		tellMixerChanged()
		assertEquals(BitPerfectReason.ACTIVE to 2, reason to system.requests)

		system.takeBack()
		tellMixerChanged()
		assertEquals(false to 2, session.state.value.isActive to system.requests)

		session.release()
		assertEquals(0, system.mixerListeners.size)
	}

	private fun tellMixerChanged() {
		system.tellMixerChanged()
		shadowOf(Looper.getMainLooper()).idle()
	}

	@Test
	fun aValueNoFileHoldsEndsIt() {
		playStudioFile()
		sound.foundInexactValue()
		assertEquals(BitPerfectReason.FORMAT_NOT_COVERED, reason)
	}

	@Test
	fun theRequestIsGivenBackAtTheEndWhenTurnedOffAndWhenThePlayerIsGone() {
		playStudioFile()
		sound.running(false)
		assertEquals(BitPerfectReason.NOTHING_PLAYS to 1, reason to system.givenBack)
		sound.running(true)
		assertEquals(BitPerfectReason.ACTIVE, reason)
		session.wish(false)
		assertEquals(BitPerfectReason.TURNED_OFF to 2, reason to system.givenBack)
		session.wish(true)
		session.release()
		assertEquals(3, system.givenBack)
	}

	@Test
	fun aSeekKeepsTheRequestAndAnotherFormatGivesItBack() {
		playStudioFile()
		sound.released(checkNotNull(sound.track))
		sound.built(track())
		assertEquals(BitPerfectReason.FADE_IN to 0, reason to system.givenBack)
		sound.fadedIn()
		assertEquals(BitPerfectReason.ACTIVE, reason)

		sound.built(track(AudioFormat.ENCODING_PCM_16BIT))
		assertEquals(BitPerfectReason.FORMAT_CHANGED to 1, reason to system.givenBack)
	}

	@Test
	fun soundOfAnotherAppEndsItUntilThatStops() {
		playStudioFile()
		val game: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build()
		system.setActivePlaybackConfigurationsFor(listOf(game), true)
		shadowOf(Looper.getMainLooper()).idle()
		assertEquals(BitPerfectReason.OTHER_SOUND, reason)

		system.setActivePlaybackConfigurationsFor(emptyList(), true)
		shadowOf(Looper.getMainLooper()).idle()
		assertEquals(BitPerfectReason.ACTIVE, reason)
	}

	@Test
	fun soundThatMovesToTheSpeakerIsNoLongerClaimed() {
		playStudioFile()
		system.output = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
		sound.judgeAgain()

		assertEquals(BitPerfectReason.OUTPUT_NOT_USB to 1, reason to system.givenBack)
		assertEquals(false, sound.isHighResolution)
	}

	@Test
	fun whatTheSystemTookBackIsAskedForOnceMoreAndAgainAfterAPause() {
		playStudioFile()
		system.isRefusing = true
		system.takeBack()
		repeat(3) { session.changed() }
		assertEquals(BitPerfectReason.NOT_GRANTED to 2, reason to system.requests)

		system.isRefusing = false
		sound.playing()
		assertEquals(BitPerfectReason.ACTIVE to 3, reason to system.requests)
	}

	@Test
	fun afterAFadeTheNextSongIsTheOneThatCounts() {
		playStudioFile()
		val next: EngineSound = session.newEngine { false }
		session.fading(true)
		next.file(bitDepth = 24)
		next.decoded(PcmFormat(bitDepth = 24, sampleRateHz = 96_000, channels = 2))
		next.built(track())
		next.fadedIn()
		assertEquals(BitPerfectReason.CROSSFADE to 0, reason to system.givenBack)

		session.heard(next)
		sound.running(false)
		session.fading(false)
		assertEquals(BitPerfectReason.ACTIVE, reason)

		next.volume(0.5f)
		assertEquals(BitPerfectReason.SOFTWARE_GAIN, reason)
	}
}
