// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class LosslessPickTest {
	private fun format(
		mime: String,
		label: String,
		isDefault: Boolean = false,
		codecs: String? = null,
	): Format =
		Format
			.Builder()
			.setSampleMimeType(mime)
			.setCodecs(codecs)
			.setLanguage("en")
			.setLabel(label)
			.setChannelCount(2)
			.setSampleRate(96_000)
			.setSelectionFlags(if (isDefault) C.SELECTION_FLAG_DEFAULT else 0)
			.build()

	private val lossy: Format = format(MimeTypes.AUDIO_AAC, "English", isDefault = true)
	private val lossless: Format = format(MimeTypes.AUDIO_FLAC, "English studio")

	private fun picked(
		vararg formats: Format,
		takesUnmixed: Boolean = true,
	): String? {
		val groups: List<Tracks.Group> =
			formats.map { format ->
				Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))
			}
		val slots = ExoTrackMapper.audioSlots(Tracks(groups), { true }, { takesUnmixed })
		val index: Int? = MainAudioPick.pick(slots.map { it.candidate }, 0, 2)
		return index?.let { slots[it].candidate.label }
	}

	@Test
	fun aLosslessTrackWinsOverTheDefaultWhenTheOutputCanTakeItUnmixed() {
		assertEquals("English studio", picked(lossy, lossless))
	}

	@Test
	fun withoutSuchAnOutputTheDefaultStays() {
		assertEquals("English", picked(lossy, lossless, takesUnmixed = false))
	}

	@Test
	fun aCommentaryTrackNeverWinsByBeingLossless() {
		assertEquals("English", picked(lossy, format(MimeTypes.AUDIO_FLAC, "Commentary")))
	}

	@Test
	fun flacIsKnownUnderEveryNameItComesWith() {
		val oldMime: Format = format("audio/x-flac", "Old mime")
		val fromPlaylist: Format = format(MimeTypes.AUDIO_FLAC, "Playlist", codecs = "fLaC")

		assertEquals("Old mime", picked(lossy, oldMime))
		assertEquals("Playlist", picked(lossy, fromPlaylist))
	}

	@Test
	fun theChipAsksTheSameQuestionAsThePick() {
		assertEquals(true, AudioTrack("audio:0", "en", "English", codec = "fLaC").isLossless)
		assertEquals(false, AudioTrack("audio:1", "en", "English", codec = "mp4a").isLossless)
	}
}
