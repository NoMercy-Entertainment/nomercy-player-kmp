// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.MediaBackend

// An item with a picture draws it well within this; one that moved this far without has none.
private const val NO_PICTURE_SECONDS = 1.0

/** What a new item is said to have reached, each at the moment it is true. */
internal class StartAnnouncer(
	private val ctx: PlayerContext,
) {
	var hasFirstFrame: Boolean = false
		private set

	private var hasToldPlaying: Boolean = false

	// Where the playhead stood when the engine said playing; null when nothing waits.
	private var heldAt: Double? = null

	init {
		// A seek moves the playhead without anything having come out.
		ctx.on(CoreEvents.Seeked) { if (heldAt != null) heldAt = ctx.backend?.currentTime() }
	}

	fun newItem() {
		hasFirstFrame = false
		hasToldPlaying = false
		heldAt = null
		ctx.isOpening = true
	}

	fun forgetEngine() {
		heldAt = null
		ctx.isOpening = false
		ctx.isReadyOwed = false
	}

	fun enginePlaying(backend: MediaBackend) {
		val isSilentStart: Boolean =
			!hasFirstFrame && (backend.reportsRenderedFirstFrame || backend.reportsPlayingBeforeOutput)
		if (isSilentStart) {
			if (heldAt == null) heldAt = backend.currentTime()
		} else {
			tellPlaying(backend)
		}
		engineOpened()
	}

	fun positionChanged(backend: MediaBackend) {
		val from: Double = heldAt ?: return
		if (ctx.playState != PlayState.PLAYING || ctx.mediaIsStale()) return

		val now: Double = backend.currentTime()
		val needed: Double = if (backend.reportsRenderedFirstFrame) NO_PICTURE_SECONDS else 0.0
		if (now > from && now - from >= needed) {
			// Output that was waited for is told before the `playing` it allows.
			if (!backend.reportsRenderedFirstFrame) tellFirstFrame()
			tellHeldPlaying()
			sayReady()
		} else if (now < from) {
			heldAt = now
		}
	}

	fun frameRendered() {
		tellFirstFrame()
		if (heldAt != null) tellHeldPlaying()
		sayReady()
	}

	fun paused() {
		heldAt = null
		sayReady()
	}

	/** The engine has read the item far enough for what was waiting on that. */
	fun engineOpened() {
		ctx.isOpening = false
		if (!ctx.loadTurn.isLocked) ctx.playPending = false
		sayReady()
	}

	// An engine with no frame signal and no silent start has its first output when it plays.
	private fun tellPlaying(backend: MediaBackend) {
		tellHeldPlaying()
		if (!backend.reportsRenderedFirstFrame) tellFirstFrame()
	}

	private fun tellFirstFrame() {
		if (hasFirstFrame) return
		hasFirstFrame = true
		ctx.emit(CoreEvents.FirstFrame, Unit)
	}

	private fun tellHeldPlaying() {
		heldAt = null
		hasToldPlaying = true
		// Ready is heard before playing, also when play was asked while the item loaded.
		ctx.isOpening = false
		sayReady()
		ctx.emit(CoreEvents.Playing, Unit)
	}

	// A start that was asked for is ready once it is heard from, just before `playing` is told.
	private fun sayReady() {
		if (!ctx.isReadyOwed || ctx.isOpening) return
		if (ctx.playState == PlayState.PLAYING && !hasToldPlaying) return

		ctx.isReadyOwed = false
		ctx.emit(CoreEvents.MediaReady, Unit)
	}
}
