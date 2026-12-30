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
import tv.nomercy.player.core.player.SettingDefaults
import tv.nomercy.player.core.ports.Clock
import tv.nomercy.player.core.ports.Storage
import tv.nomercy.player.core.ports.defaultClock
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// A new name for a new rule: what an earlier rule had put there is not read any more.
private const val STORAGE_KEY = "nm-measured-sources-4"
private val OLD_STORAGE_KEYS = listOf("nm-measured-sources", "nm-measured-sources-2", "nm-measured-sources-3")
private const val EIGHT_BITS = 8

/** One bad file is no proof of the device; two different files of the same shape are. */
private const val FILES_TO_BELIEVE = 2

/** A system may repair its decoder without a new version, so no refusal is for ever. */
private val ASK_AGAIN_AFTER: Duration = SettingDefaults.ASK_AGAIN_AFTER_SECONDS.seconds

/** What a decoder says when it refuses a format. A restriction of this moment is never among them. */
private val REFUSALS_OF_A_FORMAT: Set<ReasonCode> =
	setOf(
		ReasonCode.MEASURED_DECODE_ERROR,
		ReasonCode.VIDEO_CODEC_MISSING,
		ReasonCode.SOUND_CODEC_MISSING,
		ReasonCode.VIDEO_COMBINATION_UNSUPPORTED,
		ReasonCode.SOUND_COMBINATION_UNSUPPORTED,
	)

/** The device took the data and said nothing, and still gave no picture, no sound or too few frames. */
private val SILENT_FAILURES: Set<ReasonCode> =
	setOf(
		ReasonCode.MEASURED_BLACK_PICTURE,
		ReasonCode.MEASURED_NO_SOUND,
		ReasonCode.MEASURED_DROPPED_FRAMES,
	)

@Serializable
private data class StoredResult(
	val atSeconds: Double,
	/** The reason id of what was seen last. */
	val reason: String,
	/** What the system had said about the source before playback showed otherwise. */
	val answered: String? = null,
	/** The different files that showed it, each with when. */
	val files: Map<String, Long> = emptyMap(),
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

public class MeasuredMemoryOptions(
	public val device: String,
	public val storage: Storage? = null,
	public val outputs: () -> OutputNames = { OutputNames() },
	public val filesToBelieve: Int = FILES_TO_BELIEVE,
	public val askAgainAfter: Int = SettingDefaults.ASK_AGAIN_AFTER_SECONDS,
	public val restrictions: () -> List<Restriction> = { emptyList() },
) {
	public var playerVersion: String = KIT_VERSION
}

/** Formats this device could not play for [filesToBelieve] files. A playing file, an update or time ends it. */
public class MeasuredMemory(
	/** Names the device, its system and their versions. */
	device: String,
	/** Keeps the results after the session; without it they end with the player. */
	private val storage: Storage? = null,
	playerVersion: String = KIT_VERSION,
	/** Asked every time, because a screen or a receiver is changed while the player lives. */
	private val outputNames: () -> OutputNames = { OutputNames() },
	private val filesToBelieve: Int = FILES_TO_BELIEVE,
	/** A remembered "no" is asked again after this time. */
	private val askAgainAfter: Duration = ASK_AGAIN_AFTER,
	private val clock: Clock = defaultClock(),
) {
	private var restrictions: () -> List<Restriction> = { emptyList() }

	public constructor(options: MeasuredMemoryOptions, clock: Clock = defaultClock()) : this(
		device = options.device,
		storage = options.storage,
		playerVersion = options.playerVersion,
		outputNames = options.outputs,
		filesToBelieve = options.filesToBelieve,
		askAgainAfter = options.askAgainAfter.seconds,
		clock = clock,
	) {
		restrictions = options.restrictions
	}

	private val measuredOn: String = "$playerVersion|$device"
	private val results: MutableStateFlow<Map<String, StoredResult>> = MutableStateFlow(emptyMap())
	private val offChip: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet())

	/** Reads the results of earlier sessions. What this session measured is newer and stays. */
	public suspend fun load() {
		loadOffChip()
		OLD_STORAGE_KEYS.forEach { old -> storage?.remove(old) }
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

	private fun resultFor(key: String?): StoredResult? =
		key?.let(results.value::get)?.takeIf { it.recentFiles().size >= filesToBelieve }

	private fun StoredResult.recentFiles(): Map<String, Long> {
		val oldest: Long = clock.now() - askAgainAfter.inWholeMilliseconds
		return files.filterValues { seenAt -> seenAt > oldest }
	}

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
		// A damaged file fails in the middle; what is wrong from the first second speaks of the device.
		val speaksOfTheDevice: Boolean = failure.reason in REFUSALS_OF_A_FORMAT || failure.reason in SILENT_FAILURES
		if (!failure.isFromStart || !speaksOfTheDevice) return
		if (failure.reason == ReasonCode.MEASURED_DROPPED_FRAMES && restrictions().isNotEmpty()) return
		val names: OutputNames = outputNames()
		// Without a picture only the sound can have failed, also when the engine did not say so.
		val isSound: Boolean = failure.isSound || source.video == null
		val key: String =
			(if (isSound) source.soundKey(names, source.sound.firstOrNull()) else source.pictureKey(names))
				?: return
		results.update { measured ->
			val files: Map<String, Long> = measured[key]?.recentFiles().orEmpty() + (source.fileName() to clock.now())
			measured + (key to StoredResult(failure.atSeconds, failure.reason.id, answered, files))
		}
		save()
	}

	/** [source] came out, so the device can play its shape: what was held against it ends. */
	internal suspend fun played(
		source: SourceVersion,
		proof: PlaybackProof,
	) {
		val names: OutputNames = outputNames()
		val shown: List<String> =
			listOfNotNull(
				source.pictureKey(names)?.takeIf { proof.picture },
				source.soundKey(names, source.sound.firstOrNull())?.takeIf { proof.sound },
			)
		if (shown.none { key -> key in results.value }) return
		results.update { measured -> measured - shown.toSet() }
		save()
	}

	private suspend fun save() {
		storage?.setJSON(STORAGE_KEY, StoredResults(measuredOn, results.value), StoredResults.serializer())
	}
}

/** The same file under a fresh token is still the same file. */
private fun SourceVersion.fileName(): String = fileId ?: url.substringBefore('?')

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
): MeasuredFailure {
	// A refusal in any words reads back as a decoder that said no.
	val seen: ReasonCode =
		SILENT_FAILURES.firstOrNull { it.id == reason } ?: ReasonCode.MEASURED_DECODE_ERROR
	return MeasuredFailure(sourceId, seen, atSeconds, isSound, isFromStart = true)
}
