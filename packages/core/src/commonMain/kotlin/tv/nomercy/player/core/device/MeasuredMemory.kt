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

private const val STORAGE_KEY = "nm-measured-sources"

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
)

@Serializable
private data class StoredResults(
	/** The device and versions these results were measured with. */
	val measuredOn: String,
	val results: Map<String, StoredResult>,
)

/** What playback showed on this device, per exact values. An update of the player or the system asks again. */
public class MeasuredMemory(
	/** Names the device, its system and their versions. */
	device: String,
	/** Keeps the results after the session; without it they end with the player. */
	private val storage: Storage? = null,
	playerVersion: String = KIT_VERSION,
) {
	private val measuredOn: String = "$playerVersion|$device"
	private val results: MutableStateFlow<Map<String, StoredResult>> = MutableStateFlow(emptyMap())

	/** Reads the results of earlier sessions. What this session measured is newer and stays. */
	public suspend fun load() {
		val stored: StoredResults = storage?.getJSON(STORAGE_KEY, StoredResults.serializer()) ?: return
		if (stored.measuredOn == measuredOn) results.update { measured -> stored.results + measured }
	}

	/** A source that is made on request is another encode, so nothing measured holds for it. */
	public fun find(source: PlayableSource): MeasuredFailure? {
		if (source !is SourceVersion) return null
		val measured: Map<String, StoredResult> = results.value
		val picture: StoredResult? = source.pictureKey()?.let(measured::get)
		val result: StoredResult = picture ?: source.soundKey()?.let(measured::get) ?: return null
		val reason: ReasonCode? = REMEMBERED_REASONS[result.reason]
		val isSoundDecoder: Boolean = picture == null && reason != ReasonCode.MEASURED_NO_SOUND
		return reason?.let { MeasuredFailure(source.id, it, result.atSeconds, isSoundDecoder) }
	}

	public suspend fun add(
		source: SourceVersion,
		failure: MeasuredFailure,
	) {
		if (failure.reason.id !in REMEMBERED_REASONS) return
		val key: String = (if (failure.isSound)source.soundKey() else source.pictureKey()) ?: return
		results.update { measured -> measured + (key to StoredResult(failure.reason.id, failure.atSeconds)) }
		storage?.setJSON(STORAGE_KEY, StoredResults(measuredOn, results.value), StoredResults.serializer())
	}
}

/** Null when nobody knows the picture: such a key would hold for every other file too. */
private fun SourceVersion.pictureKey(): String? {
	val picture: VideoFacts = video?.takeIf { it.codec != VideoCodec.OTHER } ?: return null
	val values: Map<String, FactValue> = picture.combinedValues()
	return "${container.id}|$values|${picture.codecTag}|${picture.bitrate}"
}

private fun SourceVersion.soundKey(): String? {
	if (sound.isEmpty()) return null
	return "${container.id}|${sound.map { track -> track.combinedValues() }}"
}
