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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Reads the shared case file, which is copied unchanged from the contract.

internal fun handshakeResource(name: String): JsonObject {
	val stream = checkNotNull(HandshakeCasesTest::class.java.getResourceAsStream("/handshake/$name")) { "no $name" }
	return Json.parseToJsonElement(stream.bufferedReader().use { it.readText() }).jsonObject
}

internal fun JsonObject.text(name: String): String? = get(name)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

internal fun JsonObject.number(name: String): Int? = get(name)?.jsonPrimitive?.int

internal fun JsonObject.list(name: String): List<JsonElement> = get(name)?.jsonArray.orEmpty()

internal fun JsonObject.texts(name: String): List<String> = list(name).map { it.jsonPrimitive.content }

internal fun JsonObject.objects(name: String): List<JsonObject> = list(name).map { it.jsonObject }

/** Plain Kotlin values, so 60 and 60.0 are equal. */
internal fun JsonElement.plain(): Any? =
	when (this) {
		is JsonObject -> mapValues { it.value.plain() }
		is JsonArray -> map { it.plain() }
		is JsonPrimitive -> if (isString) content else booleanOrNull ?: doubleOrNull
	}

internal fun videoCodec(name: String): VideoCodec = VideoCodec.entries.single { it.id == name }

private fun soundCodec(name: String): SoundCodec = SoundCodec.entries.single { it.id == name }

private fun container(name: String): SourceContainer = SourceContainer.entries.single { it.id == name }

private fun range(name: String): VideoRange = VideoRange.entries.single { it.id == name }

internal fun offerFrom(offer: JsonObject): SourceOffer =
	SourceOffer(
		id = checkNotNull(offer.text("offer_id")),
		versions =
			offer.objects("versions").map { version ->
				SourceVersion(
					id = checkNotNull(version.text(CaseField.ID)),
					url = checkNotNull(version.text("url")),
					container = container(checkNotNull(version.text("container"))),
					bitrate = version.number("bitrate_kbps")?.times(BITS_PER_KILOBIT),
					video = version[CaseField.VIDEO]?.let { videoFrom(it.jsonObject) },
					sound = version.objects(CaseField.SOUND).map(::soundFrom),
					variantUri = version.text("variant_uri"),
				)
			},
		targets =
			offer.objects("targets").map { target ->
				RequestableSource(
					id = checkNotNull(target.text(CaseField.ID)),
					container = container(checkNotNull(target.text("container"))),
					videoAction = SourceAction.entries.single { it.id == target.text("video_action") },
					soundAction = SourceAction.entries.single { it.id == target.text("sound_action") },
					bitrate = target.number("bitrate_kbps")?.times(BITS_PER_KILOBIT),
					video = target[CaseField.VIDEO]?.let { videoFrom(it.jsonObject) },
					sound = target.objects(CaseField.SOUND).map(::soundFrom),
					isSlow = target["slow"]?.jsonPrimitive?.boolean ?: false,
				)
			},
	)

private fun videoFrom(video: JsonObject): VideoFacts {
	val unknown: List<String> = video.texts("unknown")
	val chroma: Chroma = Chroma.entries.single { it.id == (video.text("chroma") ?: "420") }
	return VideoFacts(
		codec = videoCodec(checkNotNull(video.text(CaseField.CODEC))),
		width = checkNotNull(video.number("width")),
		height = checkNotNull(video.number("height")),
		frameRate = video["frame_rate"]?.jsonPrimitive?.double,
		bitDepth = video.number("bit_depth"),
		range = video.text("range")?.let(::range),
		chroma = chroma.takeUnless { "chroma" in unknown },
		isInterlaced = if ("interlaced" in unknown) null else video["interlaced"]?.jsonPrimitive?.boolean ?: false,
		hdrVersion = video.text("hdr_version"),
		codecTag = video.text("codec_tag"),
	)
}

private fun soundFrom(sound: JsonObject): SoundFacts =
	SoundFacts(
		codec = soundCodec(checkNotNull(sound.text(CaseField.CODEC))),
		channels = sound.number("channels"),
		version = sound.text("version"),
		sampleRateHz = sound.number("sample_rate_hz"),
		bitDepth = sound.number("bit_depth"),
		language = sound.text("language"),
	)

private val ASKED = Proof.Asked("case file", "as written")

private fun <Value> known(value: Value): HostAnswer<Value> = HostAnswer.Known(value, ASKED)

/** In the case file a limit that is left out is no limit. */
private fun limit(value: Int?): HostAnswer<Int> = known(value ?: Int.MAX_VALUE)

/** Deeper than any picture of the case file. */
private const val DEEPEST: Int = 16

private val SILENT = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

/** A device of the case file. */
internal class CaseDevice(
	private val device: JsonObject,
	private val now: List<JsonObject>,
) : DeviceHost {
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
						PassthroughFormat(soundCodec(name), limit(null), known(setOf(48_000)))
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
