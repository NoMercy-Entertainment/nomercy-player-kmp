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
	private val declaredRange: (Format) -> VideoRange?,
	private val emit: (event: String, payload: Any) -> Unit,
) {
	private data class Variant(
		val format: Format,
		/** One of the `C.FORMAT_` answers of ExoPlayer. */
		val support: Int,
	)

	private val sources = PlayingSources()
	private val told: MutableSet<Pair<String, ReasonCode>> = mutableSetOf()
	private var isPlaylist: Boolean = false
	private var variants: List<Variant> = emptyList()
	private var sound: Format? = null
	private var hasToldRefusals: Boolean = false
	private var hasFailedLoad: Boolean = false
	private var measuredBitrate: Long? = null

	fun newItem(isPlaylist: Boolean) {
		this.isPlaylist = isPlaylist
		variants = emptyList()
		sound = null
		hasToldRefusals = false
		hasFailedLoad = false
		told.clear()
		sources.reset()
	}

	fun bandwidthMeasured(bitrate: Long) {
		measuredBitrate = bitrate
	}

	fun tracksChanged(tracks: Tracks) {
		variants =
			tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
				(0 until group.length).map { index -> Variant(group.getTrackFormat(index), group.getTrackSupport(index)) }
			}
		sound = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)
		if (variants.isEmpty() || hasToldRefusals) return
		hasToldRefusals = true
		tellRefusals()
	}

	fun loadStarted(format: Format) {
		val index: Int = indexOf(format) ?: return
		val hasFailed: Boolean = hasFailedLoad
		sources.loading(index.toString()) { id -> if (hasFailed) null else judged(id.toInt()) }
	}

	/** After a failed load another variant is no answer to the line or the screen. */
	fun loadEnded(hasFailed: Boolean) {
		hasFailedLoad = hasFailed
	}

	fun firstPicture(picture: ShownPicture) {
		if (sources.hasChosen) return formatChanged(picture)
		val index: Int = indexOf(picture.format) ?: return
		val verdicts: Map<Part, Verdict> = judged(index, picture.format)?.verdicts ?: return
		val id: String = index.toString()
		sources.playing(id, picture.atSeconds, picture.isPicked)
		emit(CanonicalBackendEvent.SOURCE_CHOSEN, SourceChosen(id, SourceKind.VERSION, verdicts, picture.atSeconds))
	}

	fun formatChanged(picture: ShownPicture) {
		if (!sources.hasChosen) return
		val index: Int = indexOf(picture.format) ?: return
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
		val reason: ReasonCode = reasonOf(error)
		val isSound: Boolean = isAboutSound(error)
		val index: Int? = indexOf(renderer?.rendererFormat?.takeUnless { isSound } ?: shown)
		return index?.let { judged(it) }?.refusalAfter(MeasuredFailure(index.toString(), reason, atSeconds, isSound))
	}

	/** Tells one time per item that this source is refused for this reason. */
	fun refuse(refusal: SourceRefused) {
		if (told.add(refusal.id to refusal.verdict.reason)) emit(CanonicalBackendEvent.SOURCE_REFUSED, refusal)
	}

	/** Why ExoPlayer plays none of the variants. */
	fun reasonWithoutPicture(): ReasonCode {
		val judge: SourceJudge = judgeNow()
		val refusal: SourceRefused? =
			variants.indices.firstNotNullOfOrNull { index -> judged(index, judge = judge)?.pictureRefusal() }
		return refusal?.verdict?.reason ?: reasonOfSupport(variants.firstOrNull()?.support)
	}

	// ExoPlayer keeps a variant it calls supported, unless the screen cannot show it.
	private fun tellRefusals() {
		val judge: SourceJudge = judgeNow()
		variants.forEachIndexed { index, variant ->
			judged(index, variant.format, judge)
				?.pictureRefusal()
				?.takeIf { refusal -> variant.support != C.FORMAT_HANDLED || refusal.part == Part.SCREEN }
				?.let(::refuse)
		}
	}

	// A variant keeps the id the playlist gave it; a file has one picture.
	private fun indexOf(format: Format?): Int? {
		val named: Int = if (format == null) -1 else variants.indexOfFirst { it.format.id == format.id }
		return named.takeIf { it >= 0 } ?: 0.takeIf { variants.size == 1 }
	}

	private fun judgeNow(): SourceJudge {
		val usable: Int? = measuredBitrate?.let { (it * AdaptiveTrackSelection.DEFAULT_BANDWIDTH_FRACTION).toInt() }
		return SourceJudge(host, PlaybackWishes(lineBitrate = usable))
	}

	private fun judged(
		index: Int,
		format: Format = variants[index].format,
		judge: SourceJudge = judgeNow(),
	): JudgedSource? =
		format
			.toSource(index.toString(), isPlaylist, declaredRange(format), sound)
			?.let { source -> JudgedSource(source, judge.judge(source)) }
}
