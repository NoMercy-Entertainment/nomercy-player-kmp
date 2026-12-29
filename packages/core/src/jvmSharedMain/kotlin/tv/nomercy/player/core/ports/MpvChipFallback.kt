// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.ReasonCode

/** Plays a file that fails on the graphics chip once more without it, from the same second. */
internal class MpvChipFallback(
	private val set: (name: String, value: String) -> Unit,
	private val command: (Array<String?>) -> Unit,
) {
	/** Keeps the files that only played without the chip. */
	@Volatile var memory: MeasuredMemory? = null

	private var url: String = ""
	private var position: Double = 0.0
	private var isOnChip: Boolean = false
	private var hasRetried: Boolean = false

	/** Where the second try started, until it has played long enough to be believed. */
	private var retriedAt: Double? = null

	/** Sets how the next file is decoded. Before the open: mpv picks its decoder there. */
	@Synchronized
	fun load(url: String) {
		this.url = url
		position = 0.0
		isOnChip = false
		hasRetried = false
		retriedAt = null
		val usual: String = mpvDecodingOptions[HWDEC] ?: return
		set(HWDEC, if (memory?.playsOffChip(addressOf(url)) == true) OFF else usual)
	}

	@Synchronized
	fun saw(
		path: String?,
		seconds: Double?,
	) {
		if (path != null) isOnChip = path != OFF
		if (seconds == null) return
		position = seconds
		keepWhenProven(seconds)
	}

	private fun keepWhenProven(seconds: Double) {
		val start: Double = retriedAt ?: return
		if (seconds < start + PROVEN_SECONDS) return
		retriedAt = null
		memory?.let { kept -> runBlocking { kept.addOffChip(addressOf(url)) } }
	}

	/** [takeOver] for what the watching tells. A proof that the film plays is no failure. */
	fun startsOverFor(told: Any): Boolean = told is MeasuredFailure && takeOver(told)

	/** True when the file is opened again, so nothing is to be reported. Null: mpv ended the file. */
	@Synchronized
	fun takeOver(failure: MeasuredFailure?): Boolean {
		if (!isOnChip || hasRetried) return false
		if (failure != null && failure.reason !in BROKEN_PICTURE) return false
		hasRetried = true
		retriedAt = position
		set(HWDEC, OFF)
		set("start", position.toString())
		command(arrayOf("loadfile", url, "replace", null))
		return true
	}
}

// The path of the file: the server's address and its token change, the version does not.
private fun addressOf(url: String): String = url.substringBefore('?').replaceFirst(SERVER, "")

private val SERVER = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]*""")

private val BROKEN_PICTURE: Set<ReasonCode> =
	setOf(ReasonCode.MEASURED_DECODE_ERROR, ReasonCode.MEASURED_BLACK_PICTURE)

private const val HWDEC: String = "hwdec"
private const val OFF: String = "no"
private const val PROVEN_SECONDS: Double = 2.0
