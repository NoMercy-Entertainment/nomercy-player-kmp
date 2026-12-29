// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.controllers

import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.AudioTrackState
import tv.nomercy.player.core.ports.AudioTrack

/** Previous chapter goes to the chapter before up to this many seconds into one, and restarts it later. */
public const val CHAPTER_RESTART_SECONDS: Double = 3.0

internal interface AudioTrackMethods {
	/** The audio tracks of the item. */
	fun audioTracks(): List<AudioTrack>

	/** The selected audio track; with a track, select it. */
	suspend fun audioTrack(index: Int)

	fun audioTrack(): AudioTrack?

	suspend fun audioTrack(track: AudioTrack)

	/** Who chose the audio track; with an index, select that track. */
	fun audioTrackMode(): AudioTrackState

	suspend fun audioTrackMode(index: Int)
}

internal interface ChapterMethods {
	/** The chapters of the item. */
	fun chapters(): List<Chapter>

	fun chapters(list: List<Chapter>)

	/** The chapter at the position; with an index, seek to it. */
	fun chapter(): Chapter?

	suspend fun chapter(
		index: Int,
		opts: ActionOptions,
	)

	/** Seek to the chapter at an index, from 0. */
	suspend fun seekToChapter(
		index: Int,
		opts: ActionOptions,
	)

	/** Seek to the next chapter. */
	suspend fun nextChapter(opts: ActionOptions)

	/** Seek to the chapter before. */
	suspend fun previousChapter(opts: ActionOptions)
}

/** Audio tracks and chapters. */
internal interface TrackMethods :
	AudioTrackMethods,
	ChapterMethods

/** Compiles only while [ComposedPlayer] has every method above. */
internal class TrackMethodsProof(
	private val player: ComposedPlayer,
) : TrackMethods {
	override fun audioTracks(): List<AudioTrack> = player.audioTracks()

	override suspend fun audioTrack(index: Int): Unit = player.audioTrack(index)

	override fun audioTrack(): AudioTrack? = player.audioTrack()

	override suspend fun audioTrack(track: AudioTrack): Unit = player.audioTrack(track)

	override fun audioTrackMode(): AudioTrackState = player.audioTrackMode()

	override suspend fun audioTrackMode(index: Int): Unit = player.audioTrackMode(index)

	override fun chapters(): List<Chapter> = player.chapters()

	override fun chapters(list: List<Chapter>): Unit = player.chapters(list)

	override fun chapter(): Chapter? = player.chapter()

	override suspend fun chapter(
		index: Int,
		opts: ActionOptions,
	): Unit = player.chapter(index, opts)

	override suspend fun seekToChapter(
		index: Int,
		opts: ActionOptions,
	): Unit = player.seekToChapter(index, opts)

	override suspend fun nextChapter(opts: ActionOptions): Unit = player.nextChapter(opts)

	override suspend fun previousChapter(opts: ActionOptions): Unit = player.previousChapter(opts)
}
