// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import tv.nomercy.player.core.device.Chroma
import tv.nomercy.player.core.device.DecoderPace
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.FactValue
import tv.nomercy.player.core.device.HostAnswer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PictureLimits
import tv.nomercy.player.core.device.PropertyName
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.Restriction
import tv.nomercy.player.core.device.ScreenFacts
import tv.nomercy.player.core.device.SoundCodec
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.UnaskedDeviceHost
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoDecoderFacts
import tv.nomercy.player.core.device.VideoDecoderHost

private fun <Value> known(value: Value): HostAnswer<Value> = HostAnswer.Known(value, Proof.NotKnown)

private class Paced(
	private val answer: DecoderPace,
) : PictureLimits {
	override fun longestSide(isPortrait: Boolean): HostAnswer<Int> = known(7680)

	override fun frameRate(): HostAnswer<Double> = known(120.0)

	override fun pace(
		width: Int,
		height: Int,
		frameRate: Double,
	): HostAnswer<DecoderPace> = known(answer)
}

private fun decoder(
	codec: VideoCodec,
	pace: DecoderPace,
) = VideoDecoderFacts(
	name = codec.id,
	isChip = known(true),
	profiles = known(setOf("main", "high")),
	bitDepths = known(setOf(8, 10)),
	chroma = known(setOf(Chroma.YUV420)),
	hdrVersions = known(emptySet()),
	maxLevel = known(9.0),
	maxBitrate = known(500_000_000),
	playsInterlaced = known(true),
	limits = Paced(pace),
)

/**
 * A device that answers, and whose answers a test changes. H.264 is rough here and H.265 is smooth.
 * [blocked] holds the H.265 decoder back for now.
 */
internal class ChangingDeviceHost : DeviceHost by UnaskedDeviceHost {
	val heard = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

	var blocked: Boolean = false

	/** How often the player asked for the answers again: one time for each judging. */
	var asked: Int = 0
		private set

	override val videoDecoders: VideoDecoderHost =
		object : VideoDecoderHost {
			override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> {
				val pace = if (codec == VideoCodec.H265) DecoderPace.SMOOTH else DecoderPace.MAY_STUTTER
				return known(listOf(decoder(codec, pace)))
			}
		}

	override fun containers(): HostAnswer<List<SourceContainer>> = known(SourceContainer.entries)

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> = known(true)

	override fun screen(): ScreenFacts = ScreenFacts(ranges = known(emptySet()), mapsRange = known(false))

	override fun restrictions(): List<Restriction> {
		asked += 1
		val held =
			Restriction(
				Part.VIDEO_DECODER,
				ReasonCode.OUTPUT_IN_USE,
				PropertyName.OUTPUT_OWNER,
				FactValue.Text("player"),
				FactValue.Text("call"),
				videoCodec = VideoCodec.H265,
			)
		return if (blocked) listOf(held) else emptyList()
	}

	override fun changes(): Flow<Unit> = heard

	/** Says that an answer may be different now. */
	fun change() {
		heard.tryEmit(Unit)
	}
}
