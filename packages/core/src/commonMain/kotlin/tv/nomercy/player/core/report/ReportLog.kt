// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.report

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import tv.nomercy.player.core.controllers.asEvent
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.errors.redacted
import tv.nomercy.player.core.errors.redactedCopy
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemFailed
import tv.nomercy.player.core.events.PlayerErrorEvent

private const val KEPT_FAILURES = 20
private const val KEPT_EVENTS = 60

private const val PLAY_REQUEST = "play request"
private val PLAYBACK = setOf(PLAY_REQUEST, CoreEvents.Play.name, CoreEvents.Playing.name, CoreEvents.Pause.name)

/** Events that come many times a second and say nothing about a fault. */
private val NOISE: List<String> = listOf("time", "progress", "buffer", "cue", "frame", "spectrum", "beat")

private val MEASURED: Set<ReasonCode> =
	setOf(
		ReasonCode.MEASURED_DECODE_ERROR,
		ReasonCode.MEASURED_BLACK_PICTURE,
		ReasonCode.MEASURED_NO_SOUND,
		ReasonCode.MEASURED_DROPPED_FRAMES,
	)

/** The answer of the part the fault is about. Null: the fault names no part. */
private fun answeredFor(
	verdicts: Map<Part, Verdict>,
	reason: ReasonCode,
): Verdict? =
	when (reason) {
		ReasonCode.MEASURED_NO_SOUND -> verdicts[Part.SOUND_OUTPUT] ?: verdicts[Part.SOUND_DECODER]
		ReasonCode.MEASURED_BLACK_PICTURE, ReasonCode.MEASURED_DROPPED_FRAMES -> verdicts[Part.VIDEO_DECODER]
		else -> null
	}

/** What a report needs from the events that passed, kept short. */
internal class ReportLog(
	private val currentTitle: () -> String?,
) {
	private val lock = SynchronizedObject()
	private val failures: ArrayDeque<PlayerErrorEvent> = ArrayDeque()
	private val names: ArrayDeque<String> = ArrayDeque()
	private val refusals: ArrayDeque<SourceRefused> = ArrayDeque()
	private val switches: ArrayDeque<SourceSwitched> = ArrayDeque()
	private val seenLies: ArrayDeque<PlatformLie> = ArrayDeque()
	private var playing: SourceChosen? = null
	private var lastTold: Triple<String, String, Boolean>? = null

	fun playRequested() = note(PLAY_REQUEST, Unit)

	fun note(
		name: String,
		data: Any?,
	): Unit =
		synchronized(lock) {
			val title = if (name in PLAYBACK) currentTitle() else null
			val line = if (title.isNullOrBlank()) name else "$name ${redacted(title)}"
			if (NOISE.none { it in name } && names.lastOrNull() != line) names.keep(line, KEPT_EVENTS)
			when (data) {
				is PlayerErrorEvent -> failed(data, isItem = false)
				is ItemFailed -> failed(data.error.asEvent(), isItem = true)
				is SourceChosen -> playing = data
				is SourceRefused -> refused(data)
				is SourceSwitched -> switched(data)
			}
		}

	/** Copies for a report. Counting starts again after it. */
	fun failed(): List<PlayerErrorEvent> =
		synchronized(lock) {
			val told: List<PlayerErrorEvent> =
				failures.map { kept -> kept.redactedCopy().also { copy -> copy.count = kept.count?.takeIf { it > 0 } } }
			failures.forEach { it.count = 0 }
			told
		}

	fun events(): List<String> = synchronized(lock) { names.toList() }

	fun refused(): List<SourceRefused> = synchronized(lock) { refusals.toList() }

	fun switched(): List<SourceSwitched> = synchronized(lock) { switches.toList() }

	fun lies(): List<PlatformLie> = synchronized(lock) { seenLies.toList() }

	fun chosen(): SourceChosen? = synchronized(lock) { playing }

	/** A switch is told without a new choice, so the source on screen is set here. */
	fun nowPlaying(source: SourceChosen): Unit = synchronized(lock) { playing = source }

	/** A failed item and its error are one failure, told two times. */
	private fun failed(
		error: PlayerErrorEvent,
		isItem: Boolean,
	) {
		val kept: PlayerErrorEvent = error.redactedCopy()
		val isEcho: Boolean = lastTold == Triple(kept.code, kept.message, !isItem)
		lastTold = Triple(kept.code, kept.message, isItem).takeUnless { isEcho }
		if (isEcho) return
		val last: PlayerErrorEvent? = failures.lastOrNull()
		if (last?.code == kept.code && last.message == kept.message) {
			last.count = (last.count ?: 0) + 1
		} else {
			failures.keep(kept.also { it.count = 1 }, KEPT_FAILURES)
		}
	}

	private fun refused(refusal: SourceRefused) {
		refusals.keep(refusal, KEPT_FAILURES)
		// Refused while it played: the system had said it would play.
		val at: Double = refusal.atSeconds ?: return
		if (refusal.verdict.reason !in MEASURED) return
		// The part named may be one the source was never asked about.
		val answered =
			playing?.takeIf { it.id == refusal.id }?.verdicts?.let { verdicts ->
				refusal.part?.let(verdicts::get) ?: answeredFor(verdicts, refusal.verdict.reason)
			}
		seenLies.keep(PlatformLie(refusal.id, refusal.verdict.reason, answered, at), KEPT_FAILURES)
	}

	private fun switched(move: SourceSwitched) {
		switches.keep(move, KEPT_FAILURES)
		if (move.because.reason !in MEASURED) return
		val answered = playing?.takeIf { it.id == move.from }?.verdicts?.let { answeredFor(it, move.because.reason) }
		val lie = PlatformLie(move.from, move.because.reason, answered, move.atSeconds)
		if (seenLies.none { it.sourceId == lie.sourceId && it.happened == lie.happened }) {
			seenLies.keep(lie, KEPT_FAILURES)
		}
	}

	private fun <T> ArrayDeque<T>.keep(
		value: T,
		most: Int,
	) {
		if (size == most) removeAt(0)
		addLast(value)
	}
}
