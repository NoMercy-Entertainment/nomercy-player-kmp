// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.report

import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.PlaybackCapabilities
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.errors.facts
import tv.nomercy.player.core.events.PlaybackMetrics
import tv.nomercy.player.core.events.PlayerErrorEvent

/** The system said a source would play, and then it did not. */
public data class PlatformLie(
	val sourceId: String,
	/** What was seen while it played. */
	val happened: ReasonCode,
	/** What the system had answered about that part before. Null: it was not asked. */
	val answered: Verdict? = null,
	val atSeconds: Double? = null,
)

/** One record of a playback: what the device can, what was offered and chosen, and what failed. */
public data class PlayerReport(
	/** Model, system and their versions. Null: this player cannot ask the device. */
	val device: String?,
	val capabilities: PlaybackCapabilities,
	/** One verdict per part of every offered source, by its id. Empty without an offer. */
	val offered: Map<String, Map<Part, Verdict>>,
	val chosen: SourceChosen?,
	val refused: List<SourceRefused>,
	val switched: List<SourceSwitched>,
	val lies: List<PlatformLie>,
	val failed: List<PlayerErrorEvent>,
	/** The last events of the player, oldest first. */
	val events: List<String>,
	val metrics: PlaybackMetrics,
) {
	/** The same as text, to copy into a bug report. */
	public fun asText(): String =
		buildString {
			appendLine("device: ${device ?: "not known"}")
			section("can", capabilityLines())
			section("offered", offered.map { (id, verdicts) -> "$id ${described(verdicts)}" })
			section("chosen", listOfNotNull(chosen?.let { "${it.id} at ${it.atSeconds} s ${described(it.verdicts)}" }))
			section(
				"refused",
				refused.map { "${it.id} ${it.part?.id ?: "part not known"}: ${it.verdict.reason.id}${at(it.atSeconds)}" },
			)
			section("switched", switched.map { "${it.from} to ${it.to}: ${it.because.reason.id} at ${it.atSeconds} s" })
			section("the system said yes, and then", lies.map(::described))
			section("failed", failed.map(::described))
			section("last events", events)
			appendLine("frames dropped: ${framesDropped()}")
			append("stalls: ${metrics.bufferingEvents}, ${metrics.bufferingSeconds} s")
		}

	private fun framesDropped(): String {
		val dropped: Double = metrics.droppedFrames ?: return "not known"
		return "$dropped of ${metrics.totalFrames ?: "not known"}"
	}

	private fun capabilityLines(): List<String> =
		listOf(
			"containers" to capabilities.containers,
			"video" to capabilities.video,
			"ranges" to capabilities.ranges,
			"sound" to capabilities.sound,
			"output" to capabilities.output,
		).map { (title, verdicts) ->
			"$title: " + verdicts.entries.joinToString { "${it.key} ${it.value.reason.id}" }
		}

	private fun StringBuilder.section(
		title: String,
		lines: List<String>,
	) {
		if (lines.isEmpty()) return
		appendLine("$title:")
		lines.forEach { appendLine("  $it") }
	}

	private fun described(verdicts: Map<Part, Verdict>): String =
		verdicts.entries.joinToString { "${it.key.id}=${it.value.reason.id}" }

	private fun described(lie: PlatformLie): String =
		"${lie.sourceId}: ${lie.happened.id}${at(lie.atSeconds)}, it had answered " +
			(lie.answered?.reason?.id ?: "nothing")

	private fun described(error: PlayerErrorEvent): String =
		listOfNotNull(
			error.code,
			error.reason?.id,
			error.message,
			error.facts?.toString(),
			error.count?.takeIf { it > 1 }?.let { "$it times" },
			error.traceId?.let { "trace $it" },
		).joinToString(" | ")

	private fun at(seconds: Double?): String = seconds?.let { " at $it s" } ?: ""
}
