// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tv.nomercy.player.core.ports.CanonicalBackendEvent

/** A picture that reached the screen, and when. */
internal data class ShownPicture(
	val format: Format,
	val atSeconds: Double,
	/** The viewer picked it, so the device has no reason for it. */
	val isPicked: Boolean,
)

/** Tells which variant ExoPlayer plays, which ones are refused, and why it took another one. */
@OptIn(UnstableApi::class)
internal class ExoSourceEvents(
	private val host: DeviceHost,
	declaredRange: (Format) -> VideoRange?,
	private val emit: (event: String, payload: Any) -> Unit,
	private val scope: CoroutineScope,
	private val memory: () -> MeasuredMemory? = { null },
) {
	private val variants = ExoVariants(declaredRange)
	private val sources = PlayingSources()
	private val told: MutableSet<Pair<String, ReasonCode>> = mutableSetOf()
	private val seen: MutableSet<Pair<Int, ReasonCode>> = mutableSetOf()
	private var hasToldRefusals: Boolean = false
	private var hasFailedLoad: Boolean = false
	private var measuredBitrate: Long? = null

	fun newItem(isPlaylist: Boolean) {
		variants.newItem(isPlaylist)
		hasToldRefusals = false
		hasFailedLoad = false
		told.clear()
		seen.clear()
		sources.reset()
	}

	fun bandwidthMeasured(bitrate: Long) {
		measuredBitrate = bitrate
	}

	// ExoPlayer keeps a variant it calls supported, unless the screen cannot show it.
	fun tracksChanged(tracks: Tracks) {
		variants.tracksChanged(tracks)
		if (variants.listed.isEmpty() || hasToldRefusals) return
		hasToldRefusals = true
		val judge: SourceJudge = judgeNow(memory = null)
		variants.listed.forEachIndexed { index, variant ->
			variants
				.judged(index, judge)
				?.pictureRefusal()
				?.takeIf { refusal -> variant.support != C.FORMAT_HANDLED || refusal.part == Part.SCREEN }
				?.let(::refuse)
		}
	}

	fun loadStarted(format: Format) {
		val index: Int = variants.indexOf(format) ?: return
		val hasFailed: Boolean = hasFailedLoad
		sources.loading(index.toString()) { id -> if (hasFailed) null else variants.judged(id.toInt(), judgeNow()) }
	}

	/** After a failed load another variant is no answer to the line or the screen. */
	fun loadEnded(hasFailed: Boolean) {
		hasFailedLoad = hasFailed
	}

	fun firstPicture(picture: ShownPicture) {
		if (sources.hasChosen) return formatChanged(picture)
		val index: Int = variants.indexOf(picture.format) ?: return
		val verdicts: Map<Part, Verdict> = variants.judged(index, judgeNow(), picture.format)?.verdicts ?: return
		val id: String = index.toString()
		sources.playing(id, picture.atSeconds, picture.isPicked)
		emit(CanonicalBackendEvent.SOURCE_CHOSEN, SourceChosen(id, SourceKind.VERSION, verdicts, picture.atSeconds))
	}

	fun formatChanged(picture: ShownPicture) {
		if (!sources.hasChosen) return
		val index: Int = variants.indexOf(picture.format) ?: return
		sources
			.playing(index.toString(), picture.atSeconds, picture.isPicked)
			?.let { switched -> emit(CanonicalBackendEvent.SOURCE_SWITCHED, switched) }
	}

	/** The part to blame for [error], or null when none is. [shown] is the picture that played. */
	fun refusalAfter(
		error: PlaybackException,
		shown: Format?,
		atSeconds: Double,
	): SourceRefused? {
		val renderer: ExoPlaybackException? = error as? ExoPlaybackException
		if (renderer?.type == ExoPlaybackException.TYPE_SOURCE) return null
		val isSound: Boolean = isAboutSound(error)
		val index: Int = variants.indexOf(renderer?.rendererFormat?.takeUnless { isSound } ?: shown) ?: return null
		return refusalOf(index, MeasuredFailure(index.toString(), reasonOf(error), atSeconds, isSound))
	}

	/** What the watching saw while [shown] played, one time per item. Stutter plays on, so it is only remembered. */
	fun measured(
		reason: ReasonCode,
		shown: Format?,
		atSeconds: Double,
	) {
		val index: Int = variants.indexOf(shown) ?: return
		if (!seen.add(index to reason)) return
		val failure = MeasuredFailure(index.toString(), reason, atSeconds)
		if (reason == ReasonCode.MEASURED_DROPPED_FRAMES) remember(failure) else refusalOf(index, failure)?.let(::refuse)
	}

	/** Tells one time per item that this source is refused for this reason. What was measured is remembered. */
	fun refuse(refusal: SourceRefused) {
		val reason: ReasonCode = refusal.verdict.reason
		if (!told.add(refusal.id to reason)) return
		refusal.atSeconds?.let { atSeconds ->
			remember(MeasuredFailure(refusal.id, reason, atSeconds, isSoundDecoder = refusal.part in SOUND_PARTS))
		}
		emit(CanonicalBackendEvent.SOURCE_REFUSED, refusal)
	}

	/** Why ExoPlayer plays none of the variants. */
	fun reasonWithoutPicture(): ReasonCode {
		val judge: SourceJudge = judgeNow(memory = null)
		val refusal: SourceRefused? =
			variants.listed.indices.firstNotNullOfOrNull { index -> variants.judged(index, judge)?.pictureRefusal() }
		return refusal?.verdict?.reason ?: reasonOfSupport(variants.listed.firstOrNull()?.support)
	}

	// An old answer never explains a new failure.
	private fun refusalOf(
		index: Int,
		failure: MeasuredFailure,
	): SourceRefused? = variants.judged(index, judgeNow(memory = null))?.refusalAfter(failure)

	private fun remember(failure: MeasuredFailure) {
		val memory: MeasuredMemory = memory() ?: return
		val index: Int = failure.sourceId.toInt().takeIf { it in variants.listed.indices } ?: return
		val sources: List<SourceVersion> =
			if (failure.isSound) variants.soundSources(index) else listOfNotNull(variants.source(index))
		scope.launch { sources.forEach { source -> memory.add(source, failure) } }
	}

	private fun judgeNow(memory: MeasuredMemory? = this.memory()): SourceJudge {
		val usable: Int? = measuredBitrate?.let { (it * AdaptiveTrackSelection.DEFAULT_BANDWIDTH_FRACTION).toInt() }
		return SourceJudge(host, PlaybackWishes(lineBitrate = usable), memory = memory)
	}
}
