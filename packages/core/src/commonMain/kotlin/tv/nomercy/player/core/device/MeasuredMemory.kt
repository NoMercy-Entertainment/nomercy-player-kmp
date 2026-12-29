// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import tv.nomercy.player.core.KIT_VERSION
import tv.nomercy.player.core.ports.Storage
import kotlin.math.roundToInt

private const val STORAGE_KEY = "nm-measured-sources"
private const val EIGHT_BITS = 8

/** The answers playback gives. A restriction of this moment is never among them. */
private val REMEMBERED_REASONS: Map<String, ReasonCode> =
	listOf(
		ReasonCode.MEASURED_DECODE_ERROR,
		ReasonCode.MEASURED_BLACK_PICTURE,
		ReasonCode.MEASURED_NO_SOUND,
		ReasonCode.MEASURED_DROPPED_FRAMES,
	).associateBy(ReasonCode::id)

@Serializable
private data class StoredResult(
	val reason: String,
	val atSeconds: Double,
	/** What the system had said about the source before playback showed otherwise. */
	val answered: String? = null,
)

@Serializable
private data class StoredResults(
	/** The device and versions these results were measured with. */
	val measuredOn: String,
	val results: Map<String, StoredResult>,
)

private const val OFF_CHIP_KEY = "nm-off-chip-sources"

@Serializable
private data class StoredOffChip(
	val measuredOn: String,
	val addresses: Set<String>,
)

/** What playback showed on this device, per exact values. An update of the player or the system asks again. */
public class MeasuredMemory(
	/** Names the device, its system and their versions. */
	device: String,
	/** Keeps the results after the session; without it they end with the player. */
	private val storage: Storage? = null,
	playerVersion: String = KIT_VERSION,
	/** Asked every time, because a screen or a receiver is changed while the player lives. */
	private val outputNames: () -> OutputNames = { OutputNames() },
) {
	private val measuredOn: String = "$playerVersion|$device"
	private val results: MutableStateFlow<Map<String, StoredResult>> = MutableStateFlow(emptyMap())
	private val offChip: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet())

	/** Reads the results of earlier sessions. What this session measured is newer and stays. */
	public suspend fun load() {
		loadOffChip()
		val stored: StoredResults = storage?.getJSON(STORAGE_KEY, StoredResults.serializer()) ?: return
		if (stored.measuredOn == measuredOn) results.update { measured -> stored.results + measured }
	}

	private suspend fun loadOffChip() {
		val stored: StoredOffChip = storage?.getJSON(OFF_CHIP_KEY, StoredOffChip.serializer()) ?: return
		if (stored.measuredOn == measuredOn) offChip.update { known -> stored.addresses + known }
	}

	/** True when the file at [address] only played with the graphics chip left out. */
	internal fun playsOffChip(address: String): Boolean = address in offChip.value

	/** Not a refusal: the file plays, only its decoder is another one. */
	internal suspend fun addOffChip(address: String) {
		offChip.update { known -> known + address }
		storage?.setJSON(OFF_CHIP_KEY, StoredOffChip(measuredOn, offChip.value), StoredOffChip.serializer())
	}

	// A source that is made on request is another encode, so nothing measured holds for it.

	/** What failed before: the picture, the [track] that plays, or both. */
	public fun find(
		source: PlayableSource,
		track: SoundFacts? = source.sound.firstOrNull(),
	): List<MeasuredFailure> {
		if (source !is SourceVersion) return emptyList()
		val names: OutputNames = outputNames()
		val picture: MeasuredFailure? = resultFor(source.pictureKey(names))?.toFailure(source.id, isSound = false)
		val sound: MeasuredFailure? = resultFor(source.soundKey(names, track))?.toFailure(source.id, isSound = true)
		return listOfNotNull(picture, sound)
	}

	private fun resultFor(key: String?): StoredResult? = key?.let(results.value::get)

	/** The first sound of [source] is the one that played. */
	public suspend fun add(
		source: SourceVersion,
		failure: MeasuredFailure,
	): Unit = add(source, failure, answered = null)

	internal suspend fun add(
		source: SourceVersion,
		failure: MeasuredFailure,
		answered: String?,
	) {
		if (failure.reason.id !in REMEMBERED_REASONS) return
		val names: OutputNames = outputNames()
		// Without a picture only the sound can have failed, also when the engine did not say so.
		val isSound: Boolean = failure.isSound || source.video == null
		val key: String =
			(if (isSound) source.soundKey(names, source.sound.firstOrNull()) else source.pictureKey(names))
				?: return
		val result = StoredResult(failure.reason.id, failure.atSeconds, answered)
		results.update { measured -> measured + (key to result) }
		storage?.setJSON(STORAGE_KEY, StoredResults(measuredOn, results.value), StoredResults.serializer())
	}
}

// The keys leave out what an engine never tells: the codec tag of a file and the bitrate of the picture alone.
// A value that is in the key and not known counts only for a source where it is not known either.
// An engine says 23.976 where an offer says 24.

/** Null when nobody knows the picture: such a key would hold for every other file too. */
private fun SourceVersion.pictureKey(names: OutputNames): String? {
	val picture: VideoFacts = video?.takeIf { it.codec != VideoCodec.OTHER } ?: return null
	val values: List<Any?> =
		listOf(
			picture.codec.id,
			picture.width,
			picture.height,
			picture.frameRate?.roundToInt(),
			picture.bitDepth,
			picture.decodedRange()?.id,
			picture.hdrVersion?.substringBefore('.'),
			picture.chroma?.id,
			picture.isInterlaced,
		)
	return "${names.screen}|${container.id}|$values"
}

/** The range as a decoder sees it: HDR10+ is HDR10 with extra data, and HDR needs more than 8 bits. */
private fun VideoFacts.decodedRange(): VideoRange? =
	when (range) {
		null -> VideoRange.SDR.takeIf { bitDepth == EIGHT_BITS }
		VideoRange.HDR10_PLUS -> VideoRange.HDR10
		else -> range
	}

/** Null when nobody knows the codec of the sound. */
private fun SourceVersion.soundKey(
	names: OutputNames,
	track: SoundFacts?,
): String? =
	track
		?.takeIf { it.codec != SoundCodec.OTHER }
		?.let { sound -> "${names.sound}|${container.id}|${listOf(sound.codec.id, sound.version, sound.channels)}" }

private fun StoredResult.toFailure(
	sourceId: String,
	isSound: Boolean,
): MeasuredFailure? =
	REMEMBERED_REASONS[reason]?.let { known ->
		MeasuredFailure(sourceId, known, atSeconds, isSoundDecoder = isSound && known != ReasonCode.MEASURED_NO_SOUND)
	}
