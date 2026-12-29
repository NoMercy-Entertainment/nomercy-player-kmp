// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.video

internal interface VideoSeekMethods {
	/** Whether a live stream plays. */
	fun live(): Boolean

	/** Fetch what a seek to this time reads, before the seek. */
	fun prefetchAt(
		seconds: Double,
		windowSeconds: Double?,
	)

	/** Prepare a seek to this time so it shows its first frame at once. */
	fun prerollAt(seconds: Double)

	/** Whether a seek to this time shows its first frame at once. */
	fun isPrerolled(seconds: Double): Boolean

	/** Play a named part of the item and act when the playhead leaves it. */
	suspend fun playSegment(
		segment: SegmentBoundary,
		onEnd: SegmentEndBehaviour,
	)

	/** Stop watching for the end of the part that plays. */
	fun clearSegment()
}

/** What only the video player does with the playhead. */
internal interface VideoPlaybackMethods : VideoSeekMethods

/** Compiles only while [NMVideoPlayer] has every method above. */
internal class VideoPlaybackMethodsProof(
	private val player: NMVideoPlayer,
) : VideoPlaybackMethods {
	override fun live(): Boolean = player.live()

	override fun prefetchAt(
		seconds: Double,
		windowSeconds: Double?,
	): Unit = player.prefetchAt(seconds, windowSeconds)

	override fun prerollAt(seconds: Double): Unit = player.prerollAt(seconds)

	override fun isPrerolled(seconds: Double): Boolean = player.isPrerolled(seconds)

	override suspend fun playSegment(
		segment: SegmentBoundary,
		onEnd: SegmentEndBehaviour,
	): Unit = player.playSegment(segment, onEnd)

	override fun clearSegment(): Unit = player.clearSegment()
}
