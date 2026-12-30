// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import tv.nomercy.player.core.events.EventKey

/** Which source plays, which ones do not, and why. */
public object SourceEvents {
	public val Chosen: EventKey<SourceChosen> = EventKey("source:chosen")
	public val Refused: EventKey<SourceRefused> = EventKey("source:refused")
	public val Switched: EventKey<SourceSwitched> = EventKey("source:switched")
}

public enum class SourceKind(
	public val id: String,
) {
	VERSION("version"),
	TARGET("target"),
}

public data class SourceChosen(
	val id: String,
	val kind: SourceKind,
	val verdicts: Map<Part, Verdict>,
	val atSeconds: Double,
	/** The file the source comes from. Null: the offer names none. */
	val fileId: String? = null,
)

public data class SourceRefused(
	val id: String,
	/** Null: nothing proves which part it is. */
	val part: Part?,
	val verdict: Verdict,
	/** Null: refused before it played. */
	val atSeconds: Double? = null,
)

public data class SourceSwitched(
	val from: String,
	val to: String,
	val because: Verdict,
	val atSeconds: Double,
	/** The file [to] comes from. Null: the offer names none. */
	val fileId: String? = null,
) {
	public var verdicts: Map<Part, Verdict>? = null
		private set

	internal fun withDetails(
		file: String?,
		judgments: Map<Part, Verdict>?,
	): SourceSwitched =
		copy(fileId = file ?: fileId).also { it.verdicts = judgments?.toMap() ?: verdicts }
}
