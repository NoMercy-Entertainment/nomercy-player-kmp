// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVAsset
import platform.AVFoundation.AVKeyValueStatusLoaded
import platform.AVFoundation.AVMediaCharacteristicAudible
import platform.AVFoundation.AVMediaCharacteristicContainsOnlyForcedSubtitles
import platform.AVFoundation.AVMediaCharacteristicLegible
import platform.AVFoundation.AVMediaSelectionGroup
import platform.AVFoundation.AVMediaSelectionOption
import platform.AVFoundation.AVMediaTypeClosedCaption
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentMediaSelection
import platform.AVFoundation.hasMediaCharacteristic
import platform.AVFoundation.mediaSelectionGroupForMediaCharacteristic
import platform.AVFoundation.selectMediaOption
import platform.AVFoundation.statusOfValueForKey
import kotlin.concurrent.Volatile

internal const val SELECTION_KEY = "availableMediaCharacteristicsWithMediaSelectionOptions"

@OptIn(ExperimentalForeignApi::class)
internal class AVPlayerTracks(
	private val player: AVPlayer,
	private val clearCues: () -> Unit,
) {
	@Volatile var loadedAsset: AVAsset? = null

	fun audioTracks(): List<AudioTrack> =
		optionsIn(AUDIBLE).mapIndexed { index, option ->
			AudioTrack(
				id = "audio:$index",
				language = AVTrackMapper.languageOf(option.extendedLanguageTag),
				label = AVTrackMapper.labelOf(option.displayName, option.extendedLanguageTag),
			)
		}

	fun audioTrack(): AudioTrack? = selectedIndexIn(AUDIBLE)?.let { audioTracks().getOrNull(it) }

	fun audioTrack(track: AudioTrack): Unit = select(AUDIBLE, track.id)

	fun selectFirstAudio(
		item: AVPlayerItem,
		language: String,
	) {
		val track = matchAudioTrack(audioTracks(), language) ?: return
		select(AUDIBLE, track.id, item)
	}

	fun subtitleTracks(): List<SubtitleTrack> = optionsIn(LEGIBLE).mapIndexed(::subtitleTrackOf)

	fun subtitleTrack(): SubtitleTrack? = selectedIndexIn(LEGIBLE)?.let { subtitleTracks().getOrNull(it) }

	// Null selects nothing in the group, which is AVFoundation's way of saying
	// captions off — a selection rather than an error.
	fun subtitleTrack(track: SubtitleTrack?) {
		val item: AVPlayerItem = player.currentItem ?: return
		val group: AVMediaSelectionGroup = groupFor(LEGIBLE) ?: return
		val option =
			track
				?.id
				?.substringAfter(':')
				?.toIntOrNull()
				?.let { group.options.getOrNull(it) as? AVMediaSelectionOption }
		item.selectMediaOption(option, group)
		// Deselecting the track leaves no further callback to clear the last line.
		if (option == null) clearCues()
	}

	private fun groupFor(characteristic: String): AVMediaSelectionGroup? = loadedGroup(loadedAsset, characteristic)

	private fun optionsIn(characteristic: String): List<AVMediaSelectionOption> =
		groupFor(characteristic)?.options.orEmpty().mapNotNull { it as? AVMediaSelectionOption }

	private fun selectedIndexIn(characteristic: String): Int? {
		val group: AVMediaSelectionGroup = groupFor(characteristic) ?: return null
		val selected =
			player.currentItem
				?.currentMediaSelection
				?.selectedMediaOptionInMediaSelectionGroup(group)
		return selected?.let { chosen ->
			optionsIn(characteristic).indexOfFirst { it == chosen }.takeIf { it >= 0 }
		}
	}

	private fun select(
		characteristic: String,
		id: String,
		item: AVPlayerItem? = player.currentItem,
	) {
		val group: AVMediaSelectionGroup = groupFor(characteristic) ?: return
		val option: AVMediaSelectionOption? =
			id
				.substringAfter(':')
				.toIntOrNull()
				?.let { group.options.getOrNull(it) as? AVMediaSelectionOption }
		option?.let { item?.selectMediaOption(it, group) }
	}
}

// Asked before the key is loaded, the getter blocks the thread inside AVFoundation: a watchdog kill on
// the main one. Empty until the key lands; the state flow reads again then.
@OptIn(ExperimentalForeignApi::class)
private fun loadedGroup(
	asset: AVAsset?,
	characteristic: String,
): AVMediaSelectionGroup? {
	if (asset == null || asset.statusOfValueForKey(SELECTION_KEY, null) != AVKeyValueStatusLoaded) return null

	return asset.mediaSelectionGroupForMediaCharacteristic(characteristic)
}

private fun subtitleTrackOf(
	index: Int,
	option: AVMediaSelectionOption,
): SubtitleTrack =
	SubtitleTrack(
		id = "text:$index",
		language = AVTrackMapper.languageOf(option.extendedLanguageTag),
		label = AVTrackMapper.labelOf(option.displayName, option.extendedLanguageTag),
		format = if (option.mediaType == AVMediaTypeClosedCaption) "cea-608" else "vtt",
		// Asked of the option: the list form of the characteristics is not in the generated interop.
		forced = FORCED_SUBTITLES?.let(option::hasMediaCharacteristic) ?: false,
	)

private val AUDIBLE: String = AVMediaCharacteristicAudible ?: "public.audible"
private val LEGIBLE: String = AVMediaCharacteristicLegible ?: "public.legible"
private val FORCED_SUBTITLES: String? = AVMediaCharacteristicContainsOnlyForcedSubtitles
