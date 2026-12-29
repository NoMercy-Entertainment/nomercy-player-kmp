// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSystemTest {
	private val screen = DesktopScreen("screen-one", 3840, 2160, refreshHz = 60, isHdr = true)
	private val speakers = DesktopSoundOutput("speakers-one", SoundOutputType.SPEAKER, mixChannels = 2, mixRateHz = 48_000)

	private class FakeSystem(
		var chipAnswer: Map<VideoCodec, Boolean>? = null,
		var screenAnswer: DesktopScreen? = null,
		var soundAnswer: DesktopSoundOutput? = null,
	) : DesktopSystem {
		override fun chip(): Map<VideoCodec, Boolean>? = chipAnswer

		override fun screen(): DesktopScreen? = screenAnswer

		override fun soundOutput(): DesktopSoundOutput? = soundAnswer
	}

	private val mpvFacts =
		MpvFacts(
			version = "mpv 0.40",
			decoders = listOf(MpvDecoder("hevc", "hevc"), MpvDecoder("eac3", "eac3")),
			demuxers = setOf("matroska"),
			hardwareDecoding = "no",
		)

	private fun hostOn(system: DesktopSystem) = DesktopDeviceHost(system) { mpvFacts }

	private fun judged(host: DeviceHost): Map<Part, Verdict> =
		SourceJudge(host).judge(
			SourceVersion(
				id = "a",
				url = "a.mkv",
				container = SourceContainer.MKV,
				video =
					VideoFacts(
						codec = VideoCodec.H265,
						width = 1920,
						height = 1080,
						bitDepth = 8,
						chroma = Chroma.YUV420,
						frameRate = 24.0,
						range = VideoRange.SDR,
						isInterlaced = false,
					),
				sound = listOf(SoundFacts(SoundCodec.EAC3, channels = 6, sampleRateHz = 48_000)),
			),
		)

	private fun chipOnBoard(host: DeviceHost): HostAnswer<Boolean> =
		checkNotNull(host.videoDecoders.decoders(VideoCodec.H265).orNull()).single().hasChipOnBoard

	@Test
	fun aChipThePlayerLeavesAloneIsKeptApartAndNeverSaidToBeMissing() {
		val host = hostOn(FakeSystem(chipAnswer = mapOf(VideoCodec.H265 to true)))

		assertEquals(true, chipOnBoard(host).orNull())
		assertEquals(ReasonCode.SYSTEM_SAYS_YES, judged(host).getValue(Part.VIDEO_DECODER).reason)
	}

	@Test
	fun aComputerWithoutAChipForTheCodecSaysSo() {
		val host = hostOn(FakeSystem(chipAnswer = mapOf(VideoCodec.H265 to false)))

		assertEquals(ReasonCode.NO_DECODER_CHIP, judged(host).getValue(Part.VIDEO_DECODER).reason)
	}

	@Test
	fun aSystemThatTellsNothingAboutTheChipStaysNotKnown() {
		assertNull(chipOnBoard(hostOn(FakeSystem())).orNull())
	}

	@Test
	fun aChipAnswerThatComesLateIsNotLost() {
		val system = FakeSystem()
		val host = hostOn(system)
		assertNull(chipOnBoard(host).orNull())

		system.chipAnswer = mapOf(VideoCodec.H265 to true)

		assertEquals(true, chipOnBoard(host).orNull())
	}

	@Test
	fun theMixOfTheOutputDecidesWhatIsHeardAndPassthroughStaysOff() {
		val host = hostOn(FakeSystem(soundAnswer = speakers))

		assertEquals(ReasonCode.OUTPUT_DOWNMIXED, judged(host).getValue(Part.SOUND_OUTPUT).reason)
		assertNull(host.soundOutput().passthrough.orNull())
		assertEquals(48_000, host.soundOutput().mixerRateHz.orNull())
		assertEquals(SoundOutputType.SPEAKER, host.soundOutput().type)
	}

	@Test
	fun anHdrScreenIsNamedAndTheFilmIsStillShownAsNormalColor() {
		val host = hostOn(FakeSystem(screenAnswer = screen, soundAnswer = speakers))

		assertEquals(OutputNames("screen-one 3840x2160 60 Hz HDR", "speakers-one"), host.outputNames())
		assertEquals(emptySet(), host.screen().ranges.orNull())
	}

	@Test
	fun anotherOutputWhileItPlaysIsAChange() =
		runBlocking {
			val system = FakeSystem(soundAnswer = speakers)
			val polls = CountDownLatch(5)
			val counted =
				object : DesktopSystem by system {
					override fun soundOutput(): DesktopSoundOutput? = system.soundOutput().also { polls.countDown() }
				}
			val host = DesktopDeviceHost(counted, changePollMs = 10) { mpvFacts }
			val told = AtomicInteger()
			val change = CompletableDeferred<Unit>()
			// Without a buffer the watch waits for each message to be taken, so no message can be on its way.
			val watch =
				launch {
					host.changes().buffer(Channel.RENDEZVOUS).collect {
						told.incrementAndGet()
						change.complete(Unit)
					}
				}
			assertTrue(withContext(Dispatchers.IO) { polls.await(5, TimeUnit.SECONDS) })
			assertEquals(0, told.get(), "a change was told while nothing had changed")

			system.soundAnswer = speakers.copy(name = "headphones-one")

			assertNotNull(withTimeoutOrNull(5_000) { change.await() })
			watch.cancel()
		}

	@Test
	fun aQuestionThatHangsIsNotKnownWithinItsLimit() {
		val released = CountDownLatch(1)
		val hanging =
			object : DesktopSystem by SilentSystem {
				override fun screen(): DesktopScreen? {
					released.await()
					return this@DesktopSystemTest.screen
				}
			}

		val timed = TimedSystem(hanging, limitMs = 50)

		assertNull(timed.screen())
		assertNull(timed.screen())
		released.countDown()
	}

	@Test
	fun aQuestionThatFailsIsNotKnown() {
		val broken =
			object : DesktopSystem by SilentSystem {
				override fun soundOutput(): DesktopSoundOutput? = throw UnsatisfiedLinkError("no library")
			}

		assertNull(TimedSystem(broken).soundOutput())
	}

	@Test
	fun theProfilesAChipListsNameItsCodecs() {
		val windows = chipCodecsOf(setOf("{107AF0E0-EF1A-4D19-ABA8-67A163073D13}"))
		val linux = vaCodecsOf(setOf(18))

		assertEquals(true, windows[VideoCodec.H265])
		assertEquals(false, windows[VideoCodec.AV1])
		assertEquals(true, linux[VideoCodec.H265])
		assertEquals(false, linux[VideoCodec.H264])
	}

	@Test
	fun theBusAndTheFormNameTheKindOfOutput() {
		assertEquals(SoundOutputType.BLUETOOTH, outputTypeOf("BTHENUM", 1))
		assertEquals(SoundOutputType.USB, outputTypeOf("USB", 3))
		assertEquals(SoundOutputType.HDMI, outputTypeOf("HDAUDIO", 9))
		assertEquals(SoundOutputType.SPEAKER, outputTypeOf("HDAUDIO", 1))
		assertEquals(SoundOutputType.UNKNOWN, outputTypeOf(null, null))
	}
}
