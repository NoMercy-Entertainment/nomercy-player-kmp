// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val ASKED = Proof.Asked("case file", "as written")

private fun <Value> known(value: Value): HostAnswer<Value> = HostAnswer.Known(value, ASKED)

/** In the case file a limit that is left out is no limit. */
private fun limit(value: Int?): HostAnswer<Int> = known(value ?: Int.MAX_VALUE)

/** Deeper than any picture of the case file. */
private const val DEEPEST: Int = 16

/** The case file names no rate for passthrough; every receiver takes this one. */
private const val PASSTHROUGH_RATE_HZ: Int = 48_000

private val SILENT = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

/** A device of the case file. */
internal class CaseDevice(
	private val device: JsonObject,
	private val now: List<JsonObject>,
) : DeviceHost {
	override val name: String = "case file"
	override val needsDecoderChip: Boolean = device["needs_chip"]?.jsonPrimitive?.boolean ?: false

	override val videoDecoders: VideoDecoderHost =
		object : VideoDecoderHost {
			override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> =
				known(decodersOf(CaseField.VIDEO, codec.id).map(::decoderFrom))
		}

	override val soundDecoders: SoundDecoderHost =
		object : SoundDecoderHost {
			override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> =
				known(
					decodersOf(CaseField.SOUND, codec.id).map { decoder ->
						SoundDecoderFacts(
							name = codec.id,
							versions = known(decoder.texts("versions").toSet()),
							maxChannels = limit(null),
							sampleRatesHz = known(listOf(1..Int.MAX_VALUE)),
							maxBitDepth = limit(null),
						)
					},
				)
		}

	private fun decodersOf(
		kind: String,
		codec: String,
	): List<JsonObject> = device.objects(kind).filter { it.text(CaseField.CODEC) == codec }

	override fun containers(): HostAnswer<List<SourceContainer>> = known(device.texts("containers").map(::container))

	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> = known(true)

	override fun screen(): ScreenFacts {
		val screen: JsonObject = checkNotNull(device["screen"]).jsonObject
		return ScreenFacts(
			ranges = known(screen.texts("ranges").mapTo(linkedSetOf(), ::range)),
			mapsRange = known(checkNotNull(screen["maps_range"]).jsonPrimitive.boolean),
		)
	}

	override fun soundOutput(): SoundOutputFacts {
		val output: JsonObject = checkNotNull(device["output"]).jsonObject
		return SoundOutputFacts(
			type = SoundOutputType.valueOf(checkNotNull(output.text("type")).uppercase()),
			passthrough =
				known(
					output.texts("passthrough").map { name ->
						PassthroughFormat(soundCodec(name), limit(null), known(setOf(PASSTHROUGH_RATE_HZ)))
					},
				),
			maxChannels = SILENT,
			sampleRatesHz = output["sample_rates_hz"]?.let { known(output.rates("sample_rates_hz")) } ?: SILENT,
			bitPerfectRatesHz = known(output.rates("bit_perfect_rates_hz")),
			mixerRateHz = output.number("mix_rate_hz")?.let(::known) ?: SILENT,
		)
	}

	private fun JsonObject.rates(name: String): Set<Int> = list(name).mapTo(mutableSetOf()) { it.jsonPrimitive.int }

	override fun changes(): Flow<Unit> = emptyFlow()

	private fun strainOf(entry: JsonObject): DeviceStrain? =
		DeviceStrain.entries.firstOrNull { it.reason.id == entry.text("reason") }

	override fun strains(): Set<DeviceStrain> = now.mapNotNullTo(mutableSetOf(), ::strainOf)

	override fun restrictions(): List<Restriction> =
		now.filter { strainOf(it) == null }.map { restriction ->
			val reason: ReasonCode = ReasonCode.entries.single { it.id == restriction.text("reason") }
			Restriction(
				part = if (reason == ReasonCode.TURNED_OFF_BY_USER) Part.SOUND_OUTPUT else Part.VIDEO_DECODER,
				reason = reason,
				property = checkNotNull(restriction.text("property")),
				source = factOf(checkNotNull(restriction.number("source"))),
				device = factOf(checkNotNull(restriction.number("device"))),
				videoCodec = restriction.text(CaseField.CODEC)?.let(::videoCodec),
			)
		}
}

private fun decoderFrom(decoder: JsonObject): VideoDecoderFacts =
	VideoDecoderFacts(
		name = checkNotNull(decoder.text(CaseField.CODEC)),
		isChip = decoder["chip"]?.let { known(it.jsonPrimitive.boolean) } ?: SILENT,
		profiles = SILENT,
		bitDepths = known((1..(decoder.number("max_bit_depth") ?: DEEPEST)).toSet()),
		chroma = known(Chroma.entries.toSet()),
		hdrVersions = known(decoder.texts("hdr_versions").toSet()),
		maxLevel = known(Double.MAX_VALUE),
		maxBitrate = limit(null),
		playsInterlaced = SILENT,
		limits = CasePictureLimits(decoder),
	)

private class CasePictureLimits(
	private val decoder: JsonObject,
) : PictureLimits {
	override fun longestSide(isPortrait: Boolean): HostAnswer<Int> = limit(decoder.number("max_side"))

	override fun frameRate(): HostAnswer<Double> =
		known(decoder["max_frame_rate"]?.jsonPrimitive?.double ?: Double.MAX_VALUE)

	override fun pace(
		width: Int,
		height: Int,
		frameRate: Double,
	): HostAnswer<DecoderPace> {
		val pixelLimit: Int = decoder.number("max_pixels_per_second") ?: Int.MAX_VALUE
		val isSmooth: Boolean? = decoder["smooth"]?.jsonPrimitive?.boolean
		return when {
			width * height * frameRate > pixelLimit -> known(DecoderPace.TOO_MUCH)
			isSmooth == null -> HostAnswer.NotKnown(ReasonCode.SYSTEM_UNRELIABLE)
			else -> known(if (isSmooth) DecoderPace.SMOOTH else DecoderPace.MAY_STUTTER)
		}
	}
}
