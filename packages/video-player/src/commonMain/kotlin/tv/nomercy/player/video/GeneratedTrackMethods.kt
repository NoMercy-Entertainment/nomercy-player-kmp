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

import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.AudioTrackState
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.SidecarTracksInput

internal interface SubtitleMethods {
	/** The subtitle tracks of the item. */
	fun subtitles(): List<SubtitleTrack>

	/** The selected subtitle track; with a choice, select it or turn subtitles off. */
	suspend fun subtitle(index: Int)

	fun subtitle(): SubtitleTrack?

	suspend fun subtitle(track: SubtitleTrack?)

	/** How subtitles look; with a value, change it. */
	fun subtitleStyle(): SubtitleStyle

	fun subtitleStyle(style: SubtitleStyle)

	/** Add a subtitle file to the playing item. */
	fun addSubtitleTrack(
		track: SubtitleTrack,
		opts: ActionOptions,
	): SubtitleTrack

	/** Remove an added subtitle file. */
	suspend fun removeSubtitleTrack(
		id: String,
		opts: ActionOptions,
	)

	/** Select the next audio track, around to the first. */
	fun cycleAudioTracks()
}

internal interface DescriptionMethods {
	/** The description tracks of the item. */
	fun descriptionTracks(): List<SubtitleTrack>

	/** The selected description track. */
	fun descriptionTrack(): SubtitleTrack?

	/** Select a description track, or none. */
	suspend fun setDescriptionTrack(id: String?)
}

internal interface VideoTrackCommands {
	/** Select the next subtitle track, through off. */
	suspend fun cycleSubtitles()

	/** Web says whether a subtitle shows; native says who chose the track. */
	fun subtitleState(): AudioTrackState

	/** Put the files of another version of the film in place of the old ones. */
	suspend fun replaceSidecarTracks(input: SidecarTracksInput)
}

/** Subtitle and description tracks of the video player. */
internal interface VideoTrackMethods :
	SubtitleMethods,
	DescriptionMethods,
	VideoTrackCommands

/** Compiles only while [NMVideoPlayer] has every method above. */
internal class VideoTrackMethodsProof(
	private val player: NMVideoPlayer,
) : VideoTrackMethods {
	override fun subtitles(): List<SubtitleTrack> = player.subtitles()

	override suspend fun subtitle(index: Int): Unit = player.subtitle(index)

	override fun subtitle(): SubtitleTrack? = player.subtitle()

	override suspend fun subtitle(track: SubtitleTrack?): Unit = player.subtitle(track)

	override fun subtitleStyle(): SubtitleStyle = player.subtitleStyle()

	override fun subtitleStyle(style: SubtitleStyle): Unit = player.subtitleStyle(style)

	override fun addSubtitleTrack(
		track: SubtitleTrack,
		opts: ActionOptions,
	): SubtitleTrack = player.addSubtitleTrack(track, opts)

	override suspend fun removeSubtitleTrack(
		id: String,
		opts: ActionOptions,
	): Unit = player.removeSubtitleTrack(id, opts)

	override fun cycleAudioTracks(): Unit = player.cycleAudioTracks()

	override fun descriptionTracks(): List<SubtitleTrack> = player.descriptionTracks()

	override fun descriptionTrack(): SubtitleTrack? = player.descriptionTrack()

	override suspend fun setDescriptionTrack(id: String?): Unit = player.setDescriptionTrack(id)

	override suspend fun cycleSubtitles(): Unit = player.cycleSubtitles()

	override fun subtitleState(): AudioTrackState = player.subtitleState()

	override suspend fun replaceSidecarTracks(input: SidecarTracksInput): Unit = player.replaceSidecarTracks(input)
}
