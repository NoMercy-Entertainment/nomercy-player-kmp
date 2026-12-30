// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PassthroughFormat
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SoundDecoderFacts
import tv.nomercy.player.core.device.SoundDecoderHost
import tv.nomercy.player.core.device.SoundFacts
import tv.nomercy.player.core.device.SoundOutputFacts
import tv.nomercy.player.core.device.SoundOutputType
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.LoadOptions
import kotlin.test.Test
import kotlin.test.assertEquals

private fun <Value> reported(value: Value): HostAnswer<Value> = HostAnswer.Known(value, Proof.NotKnown)

// The device decodes AAC. Only the receiver can play the encoded surround stream.
private class SoundRoute(
	val device: ChangingDeviceHost = ChangingDeviceHost(),
) : DeviceHost by device,
	SoundDecoderHost {
	var receiver = false
	override val soundDecoders: SoundDecoderHost get() = this

	override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> {
		val rates = reported(listOf(8_000..48_000))
		val aac = SoundDecoderFacts("stereo", reported(emptySet()), reported(2), rates, reported(16))
		return reported(if (codec == SoundCodec.AAC) listOf(aac) else emptyList())
	}

	override fun soundOutput(): SoundOutputFacts {
		val direct = PassthroughFormat(SoundCodec.EAC3, reported(6), reported(setOf(48_000)))
		return UnaskedDeviceHost.soundOutput().copy(
			type = if (receiver) SoundOutputType.HDMI else SoundOutputType.BLUETOOTH,
			passthrough = reported(if (receiver) listOf(direct) else emptyList()),
			maxChannels = reported(if (receiver) 6 else 2),
		)
	}
}

class RestSoundRouteTest {
	private val route = SoundRoute()
	private val engine = HostedEngine(route)
	private val surround = version(SoundCodec.EAC3, 6)
	private val stereo = version(SoundCodec.AAC, 2)

	private fun version(
		codec: SoundCodec,
		channels: Int,
	) = SourceVersion(
		codec.id,
		"https://example.com/${codec.id}.mp4",
		SourceContainer.MP4,
		sound = listOf(SoundFacts(codec, channels = channels)),
	)

	private suspend fun TestScope.playing(receiver: Boolean): ComposedPlayer {
		route.receiver = receiver
		val player = ComposedPlayer(backend = engine, video = engine, scope = backgroundScope, storage = InMemoryStorage())
		player.setup(PlayerConfig(audioFocus = false))
		val item = ChangedItem("song", SourceOffer("offer", listOf(surround, stereo), emptyList()))
		player.load(item, LoadOptions(autoplay = true))
		player.play()
		runCurrent()
		return player
	}

	private fun TestScope.changeOutput(receiver: Boolean) {
		engine.tick(12.0)
		route.receiver = receiver
		route.device.change()
		advanceTimeBy(1_001)
		runCurrent()
	}

	private fun assertMove(
		from: SourceVersion,
		to: SourceVersion,
	) {
		assertEquals(listOf(from.url, to.url), engine.loads.map { it.first })
		val resumed = engine.loads.last().second
		assertEquals(12_000L, resumed.startPositionMs)
		assertEquals(true, resumed.autoplay)
	}

	// sound/stereo-fallback
	@Test
	fun stereoOutputStartsWithThePlayableAacVersion() =
		runTest {
			playing(receiver = false)
			assertEquals(stereo.url, engine.loads.single().first)
		}

	// sound/hotplug
	@Test
	fun theAppSeesSurroundSupportOnlyWhileHdmiIsConnected() =
		runTest {
			val player = playing(receiver = false)

			suspend fun answer() = player.judge(surround).getValue(Part.SOUND_OUTPUT).reason
			assertEquals(ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED, answer())
			changeOutput(receiver = true)
			assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, answer())
			changeOutput(receiver = false)
			assertEquals(ReasonCode.OUTPUT_PASSTHROUGH_UNSUPPORTED, answer())
		}

	// sound/route-fallback
	@Test
	fun losingTheReceiverContinuesInStereoAtTheSameSecond() =
		runTest {
			playing(receiver = true)
			changeOutput(receiver = false)
			assertMove(surround, stereo)
		}

	// sound/route-upgrade
	@Test
	fun connectingTheReceiverContinuesInDirectSurroundAtTheSameSecond() =
		runTest {
			val player = playing(receiver = false)
			changeOutput(receiver = true)
			assertMove(stereo, surround)
			assertEquals(ReasonCode.OUTPUT_PASSTHROUGH, player.judge(surround).getValue(Part.SOUND_OUTPUT).reason)
		}
}
