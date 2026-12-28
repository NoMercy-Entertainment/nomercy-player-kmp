// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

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
	val stream = checkNotNull(CaseField::class.java.getResourceAsStream("/handshake/$name")) { "no $name" }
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

internal fun soundCodec(name: String): SoundCodec = SoundCodec.entries.single { it.id == name }

internal fun container(name: String): SourceContainer = SourceContainer.entries.single { it.id == name }

internal fun range(name: String): VideoRange = VideoRange.entries.single { it.id == name }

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
