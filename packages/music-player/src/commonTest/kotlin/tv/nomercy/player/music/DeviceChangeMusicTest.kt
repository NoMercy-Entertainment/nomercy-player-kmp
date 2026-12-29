// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.FactValue
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.PropertyName
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.Restriction
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundDecoderFacts
import tv.nomercy.player.core.device.SoundDecoderHost
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SoundOutputFacts
import tv.nomercy.player.core.device.SoundOutputType
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.testing.FakeDeviceHost
import kotlin.test.Test
import kotlin.test.assertEquals

private fun <Value> known(value: Value): HostAnswer<Value> = HostAnswer.Known(value, Proof.NotKnown)

private data class ChangedTrack(
	override val offer: SourceOffer,
	override val id: String,
	override val url: String = "",
	override val title: String? = null,
) : PlaylistItem

/** A sound output that knows FLAC plays well here and nothing about MP3. [blocked] holds FLAC back for now. */
private class ChangingOutput : DeviceHost by FakeDeviceHost() {
	val heard = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

	var blocked: Boolean = false

	override val soundDecoders: SoundDecoderHost =
		object : SoundDecoderHost {
			override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> =
				known(
					listOf(
						SoundDecoderFacts(
							codec.id,
							versions = known(emptySet()),
							maxChannels = known(8),
							sampleRatesHz = known(listOf(8_000..192_000)),
							maxBitDepth = known(32),
							takesEveryForm = true,
						),
					),
				)
		}

	override fun containers(): HostAnswer<List<SourceContainer>> = known(SourceContainer.entries)

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> =
		if (container == SourceContainer.FLAC) known(true) else HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

	override fun soundOutput(): SoundOutputFacts =
		SoundOutputFacts(
			type = SoundOutputType.SPEAKER,
			passthrough = known(emptyList()),
			maxChannels = known(8),
			sampleRatesHz = known(setOf(44_100)),
			bitPerfectRatesHz = known(emptySet()),
			mixerRateHz = known(44_100),
		)

	override fun restrictions(): List<Restriction> {
		val held =
			Restriction(
				Part.SOUND_OUTPUT,
				ReasonCode.OUTPUT_IN_USE,
				PropertyName.OUTPUT_OWNER,
				FactValue.Text("player"),
				FactValue.Text("call"),
				soundCodec = SoundCodec.FLAC,
			)
		return if (blocked) listOf(held) else emptyList()
	}

	override fun changes(): Flow<Unit> = heard
}

private fun version(
	id: String,
	codec: SoundCodec,
	container: SourceContainer,
) = SourceVersion(
	id,
	"https://example.com/$id",
	container,
	sound = listOf(SoundFacts(codec, channels = 2, sampleRateHz = 44_100)),
)

/** The sound output of the device changes while the music player plays. */
class DeviceChangeMusicTest {
	private val output = ChangingOutput()
	private val lossless = version("flac", SoundCodec.FLAC, SourceContainer.FLAC)
	private val small = version("mp3", SoundCodec.MP3, SourceContainer.MP3)
	private val first = ChangedTrack(SourceOffer("offer-1", listOf(small, lossless), emptyList()), id = "first")
	private val second = ChangedTrack(SourceOffer("offer-2", listOf(small, lossless), emptyList()), id = "second")

	// The player listens to the engine's host from the moment it attaches it, so the engine has it first.
	private fun <Engine : SilentBackend> heard(engine: Engine): Engine = engine.also { it.deviceHost = output }

	private suspend fun TestScope.playing(
		backend: SilentBackend,
		player: NMMusicPlayer = NMMusicPlayer(backend, scope = backgroundScope),
	): NMMusicPlayer {
		player.setup()
		player.ready().await()
		player.queue(listOf(first, second))
		player.play()
		runCurrent()
		return player
	}

	private fun TestScope.change() {
		output.heard.tryEmit(Unit)
		advanceTimeBy(1_001)
		runCurrent()
	}

	@Test
	fun aSongDoesNotLeaveForABetterFile() =
		runTest {
			output.blocked = true
			val backend = heard(SilentBackend())
			playing(backend)
			output.blocked = false
			change()

			assertEquals(listOf(small.url), backend.loadedUrls)
		}

	@Test
	fun aSongLeavesAFileThatBecomesNoAtTheSameSecond() =
		runTest {
			val backend = heard(SilentBackend())
			playing(backend)
			backend.currentTime(42.0)
			output.blocked = true
			change()

			assertEquals(listOf(lossless.url, small.url), backend.loadedUrls)
		}

	@Test
	fun theNextSongIsMadeReadyAgainForTheNewOutput() =
		runTest {
			val backend = heard(TwoTrackBackend())
			val player = NMMusicPlayer(backend, transitions = backend, scope = backgroundScope)
			playing(backend, player).prepareNext(second)
			output.blocked = true
			change()

			val secondSlot = backend.calls.filter { it != "disposeSecondary" }
			assertEquals(listOf("loadSecondary:${lossless.url}", "loadSecondary:${small.url}"), secondSlot)
		}

	@Test
	fun aRunningCrossfadeIsNotCut() =
		runTest {
			val backend = heard(SlowFadeBackend())
			val player = playing(backend, NMMusicPlayer(backend, transitions = backend, scope = backgroundScope))
			backgroundScope.launch { player.crossfadeTo(second, 2.0) }
			runCurrent()
			output.blocked = true
			change()

			assertEquals(listOf(lossless.url), backend.loadedUrls)
		}
}
