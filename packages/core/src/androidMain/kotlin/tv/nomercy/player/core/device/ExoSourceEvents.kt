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
import tv.nomercy.player.core.ports.OfferedVariants

/** A picture that reached the screen, and when. */
internal data class ShownPicture(
	val format: Format,
	val atSeconds: Double,
	/** The viewer picked it, so the device has no reason for it. */
	val isPicked: Boolean,
)

/** The picture or sound of [shown] came out, so nothing remembered speaks against its shape. */
internal fun ExoSourceEvents.played(
	proof: PlaybackProof,
	shown: Format?,
) {
	val memory: MeasuredMemory = memory() ?: return
	val index: Int = variants.indexOf(shown) ?: return
	val offeredVersion: SourceVersion? = variants.offeredAt(index) as? SourceVersion
	val sources: List<SourceVersion> = offeredVersion?.let(::listOf) ?: variants.soundSources(index)
	scope.launch { sources.forEach { source -> memory.played(source, proof) } }
}

/** Remembers [failure] for the shape of variant [index]. */
private fun ExoSourceEvents.keep(
	index: Int,
	failure: MeasuredFailure,
) {
	val memory: MeasuredMemory = memory() ?: return
	val sources: List<SourceVersion> =
		if (failure.isSound) variants.soundSources(index) else listOfNotNull(variants.source(index))
	scope.launch { sources.forEach { source -> memory.add(source, failure) } }
}

/** Tells which variant ExoPlayer plays, which ones are refused, and why it took another one. */
@OptIn(UnstableApi::class)
internal class ExoSourceEvents(
	private val host: DeviceHost,
	declaredRange: (Format) -> VideoRange?,
	private val emit: (event: String, payload: Any) -> Unit,
	val scope: CoroutineScope,
	val memory: () -> MeasuredMemory? = { null },
	/** Of the engine on screen. With an offer the player tells the refusals and remembers what was measured. */
	private val offered: () -> OfferedVariants? = { null },
) {
	val variants = ExoVariants(declaredRange, offered)
	private val hasOffer: Boolean get() = offered()?.hasOffer == true

	/** The variant of the last piece that was asked for. */
	private var loadingIndex: Int? = null
	private val sources = PlayingSources()
	private val told: MutableSet<Pair<String, ReasonCode>> = mutableSetOf()
	private val seen: MutableSet<Pair<Int, ReasonCode>> = mutableSetOf()
	private var hasToldRefusals: Boolean = false

	/** After a failed load another variant is no answer to the line or the screen. */
	var hasFailedLoad: Boolean = false
	private var measuredBitrate: Long? = null

	fun newItem(isPlaylist: Boolean) {
		variants.newItem(isPlaylist)
		measuredBitrate = null
		hasToldRefusals = false
		hasFailedLoad = false
		loadingIndex = null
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
		val isTold: Boolean = hasToldRefusals || hasOffer
		if (isTold || variants.listed.isEmpty()) return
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
		loadingIndex = index
		val hasFailed: Boolean = hasFailedLoad
		sources.loading(variants.idAt(index)) { id -> if (hasFailed) null else variants.judged(id, judgeNow()) }
	}

	fun firstPicture(picture: ShownPicture) {
		if (sources.hasChosen) return formatChanged(picture)
		val index: Int = variants.indexOf(picture.format) ?: return
		val verdicts: Map<Part, Verdict> = variants.judged(index, judgeNow(), picture.format)?.verdicts ?: return
		val id: String = variants.idAt(index)
		val kind: SourceKind = if (variants.offeredAt(index) is RequestableSource) SourceKind.TARGET else SourceKind.VERSION
		sources.playing(id, picture.atSeconds, picture.isPicked)
		emit(CanonicalBackendEvent.SOURCE_CHOSEN, SourceChosen(id, kind, verdicts, picture.atSeconds))
	}

	fun formatChanged(picture: ShownPicture) {
		if (!sources.hasChosen) return
		val index: Int = variants.indexOf(picture.format) ?: return
		sources
			.playing(variants.idAt(index), picture.atSeconds, picture.isPicked)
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

	/** [error] with the id of the offer. Null when nothing tells which of its versions stopped. */
	fun offeredFailure(
		error: PlaybackException,
		shown: Format?,
		atSeconds: Double,
	): MeasuredFailure? {
		val renderer: ExoPlaybackException? = error as? ExoPlaybackException
		val isSound: Boolean = isAboutSound(error)
		val isSource: Boolean = renderer?.type == ExoPlaybackException.TYPE_SOURCE
		val failed: Format? = renderer?.rendererFormat?.takeUnless { isSound } ?: shown
		val index: Int? = loadingIndex.takeIf { isSource } ?: variants.indexOf(failed)
		val source: PlayableSource? = index?.let(variants::offeredAt)
		return source?.let { MeasuredFailure(it.id, reasonOf(error), atSeconds, isSound, isRefusedAtStart(error)) }
	}

	/** What the watching saw while [shown] played, one time per item. Stutter plays on, so it is only remembered. */
	fun measured(
		reason: ReasonCode,
		shown: Format?,
		atSeconds: Double,
		isFromStart: Boolean = false,
	) {
		val index: Int = variants.indexOf(shown) ?: return
		// While loading fails, the network explains what is seen and the device is not to blame.
		if (hasFailedLoad || !seen.add(index to reason)) return
		val id: String = if (hasOffer) variants.offeredAt(index)?.id.orEmpty() else index.toString()
		val failure = MeasuredFailure(id, reason, atSeconds, isFromStart = isFromStart)
		if (hasOffer) {
			emit(CanonicalBackendEvent.SOURCE_MEASURED, failure)
			return
		}
		if (reason != ReasonCode.MEASURED_DROPPED_FRAMES) refusalOf(index, failure)?.let(::refuse)
		keep(index, failure.on(host))
	}

	/** Tells one time per item that this source is refused for this reason. */
	fun refuse(refusal: SourceRefused) {
		if (!told.add(refusal.id to refusal.verdict.reason)) return
		emit(CanonicalBackendEvent.SOURCE_REFUSED, refusal)
	}

	/** The player gave up on [refusal] after [error]. A format refused at the start is remembered. */
	fun givenUp(
		refusal: SourceRefused,
		error: PlaybackException,
	) {
		refuse(refusal)
		val index: Int? = refusal.id.toInt().takeIf { it in variants.listed.indices }
		if (index == null || !isRefusedAtStart(error)) return
		val isSound: Boolean = refusal.part in SOUND_PARTS
		val atSeconds: Double = refusal.atSeconds ?: 0.0
		keep(index, MeasuredFailure(refusal.id, refusal.verdict.reason, atSeconds, isSound, isFromStart = true))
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

	private fun judgeNow(memory: MeasuredMemory? = this.memory()): SourceJudge {
		val usable: Int? = measuredBitrate?.let { (it * AdaptiveTrackSelection.DEFAULT_BANDWIDTH_FRACTION).toInt() }
		return SourceJudge(host, PlaybackWishes(lineBitrate = usable), memory = memory)
	}
}
