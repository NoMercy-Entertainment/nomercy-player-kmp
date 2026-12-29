// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

private val STRAIN_REASONS: Set<ReasonCode> = DeviceStrain.entries.mapTo(mutableSetOf(), DeviceStrain::reason)

/** The first of [parts] that says no. A hot or busy device takes no source away, so it explains nothing. */
internal fun JudgedSource.refusalIn(parts: List<Part>): SourceRefused? =
	parts.firstNotNullOfOrNull { part ->
		(verdicts[part] as? Verdict.Refused)
			?.takeUnless { verdict -> verdict.reason in STRAIN_REASONS }
			?.let { verdict -> SourceRefused(source.id, part, verdict) }
	}

/** The first part that keeps this source from giving a picture. */
internal fun JudgedSource.pictureRefusal(): SourceRefused? = refusalIn(PICTURE_PARTS)

/**
 * Why automatic quality left [from] for [to]: the line or the screen. Null when neither explains it,
 * for example after a smaller picture box: a guess is no reason.
 */
internal fun switchReason(
	from: JudgedSource,
	to: JudgedSource,
): Verdict? {
	val oldBitrate: Int = from.source.bitrate ?: 0
	val newBitrate: Int = to.source.bitrate ?: 0
	val oldScreen: Verdict? = from.verdicts[Part.SCREEN]
	val isScreenWorse: Boolean = oldScreen is Verdict.Refused || oldScreen?.isAnswer(AcceptedAnswer.PLAYS) == true
	return when {
		from.isRefused(Part.LINE) && newBitrate < oldBitrate -> from.verdicts[Part.LINE]
		isScreenWorse && to.isAnswer(Part.SCREEN, AcceptedAnswer.PLAYS_WELL) -> oldScreen
		newBitrate > oldBitrate -> to.verdicts[Part.LINE]?.takeIf { it.reason == ReasonCode.LINE_FITS }
		else -> null
	}
}

/** Follows which source of one item is on screen, and why the player took the next one. */
internal class PlayingSources {
	private var playing: String? = null
	private var loading: String? = null

	/** Noted when a source starts to load: the measured line moves before that source is on screen. */
	private val reasons: MutableMap<String, Verdict> = mutableMapOf()

	val hasChosen: Boolean get() = playing != null

	/** A new item is chosen again. */
	fun reset() {
		playing = null
		loading = null
		reasons.clear()
	}

	/** Called for every piece that loads. [judgeNow] is only asked when another source starts. */
	fun loading(
		id: String,
		judgeNow: (String) -> JudgedSource?,
	) {
		val before: String? = loading ?: playing
		loading = id
		if (before == null || before == id) return
		val from: JudgedSource? = judgeNow(before)
		val to: JudgedSource? = judgeNow(id)
		val because: Verdict? = if (from == null || to == null) null else switchReason(from, to)
		if (because == null) reasons.remove(id) else reasons[id] = because
	}

	/** [id] is on screen. A source the viewer picked has no reason of the device. */
	fun playing(
		id: String,
		atSeconds: Double,
		isPicked: Boolean,
	): SourceSwitched? {
		val from: String? = playing
		val because: Verdict? = reasons.remove(id).takeUnless { isPicked }
		playing = id
		// A change nothing explains is still told.
		return from?.takeIf { it != id && !isPicked }?.let { left ->
			val verdict: Verdict = because ?: notKnown(ReasonCode.UNEXPLAINED_ERROR, Proof.Measured(atSeconds))
			SourceSwitched(left, id, verdict, atSeconds)
		}
	}
}
