// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import tv.nomercy.player.core.device.DecodeCodec
import tv.nomercy.player.core.device.ReasonCode

internal fun unsupportedTrack(tracks: Tracks): Tracks.Group? {
	val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
	val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
	return when {
		video.isNotEmpty() && video.none { it.isSupported } -> video.first()
		audio.isNotEmpty() && audio.all { it.lacksAudioDecoder() } -> audio.first()
		else -> null
	}
}

private fun Tracks.Group.lacksAudioDecoder(): Boolean =
	(0 until length).all { index ->
		val support = getTrackSupport(index)
		support == C.FORMAT_UNSUPPORTED_TYPE || support == C.FORMAT_UNSUPPORTED_SUBTYPE
	}

// Media3's view of a stream, turned into the library's.
//
// Pure on purpose: it takes a Tracks snapshot and returns lists, touching no
// player and no thread. Everything that can be got wrong here — a dynamic range
// read from the wrong field, a language tag that arrives null, a codec string
// that is a full RFC 6381 descriptor rather than a family — is got wrong
// silently, and a function that can be handed a fabricated Format is the only
// way to see it before a device does.
public object ExoTrackMapper {
	public fun qualityLevels(tracks: Tracks): List<QualityLevel> =
		qualitySlots(tracks).mapNotNull { (group, index) ->
			qualityOf(group.getTrackFormat(index))?.markedFor(group.getTrackSupport(index))
		}

	// The quality list and the override that picks a row from it count the same tracks.
	internal fun qualitySlots(tracks: Tracks): List<Pair<Tracks.Group, Int>> =
		tracks.groups
			.filter { it.type == C.TRACK_TYPE_VIDEO }
			.flatMap { group -> (0 until group.length).map { index -> group to index } }
			.filter { (group, index) -> isQuality(group.getTrackFormat(index)) }

	private fun isQuality(format: Format): Boolean = format.height != Format.NO_VALUE && !isKeyFrameOnly(format)

	// A key-frame-only track is there for scrubbing and cannot be watched.
	internal fun isKeyFrameOnly(format: Format): Boolean = format.roleFlags and C.ROLE_FLAG_TRICK_PLAY != 0

	public fun audioTracks(tracks: Tracks): List<AudioTrack> =
		formatsOf(tracks, C.TRACK_TYPE_AUDIO).mapIndexed { index, format ->
			AudioTrack(
				// Positional, not format.id: HLS renditions routinely share one
				// non-null Format.id across every language variant, which made
				// every row in the picker compare equal to "the selected track"
				// — confirmed live, real TV, 2026-08-15 (every subtitle option
				// showed selected at once). Positional is unique by construction
				// within one Tracks snapshot; selectByTypeOnMain resolves back
				// through the same flattened order.
				id = "audio:$index",
				language = format.language ?: UNKNOWN_LANGUAGE,
				label = ExoFormatMapper.resolveLabel(format.label, format.language),
				channels = format.channelCount.takeIf { it != Format.NO_VALUE } ?: DEFAULT_CHANNELS,
				codec = ExoFormatMapper.codecFamily(format.codecs, format.sampleMimeType),
				sampleRateHz = format.sampleRate.takeIf { it != Format.NO_VALUE },
				bitDepth = BIT_DEPTHS[format.pcmEncoding],
			).withDefault(format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0)
		}

	// One entry per audio track, in the same flat order as audioTracks(), with
	// the group and index an override needs to select it.
	internal class AudioSlot(
		val group: Tracks.Group,
		val index: Int,
		val candidate: AudioPickCandidate,
	)

	internal fun audioSlots(
		tracks: Tracks,
		decodesNatively: (Format) -> Boolean,
		takesUnmixed: (Format) -> Boolean = { false },
	): List<AudioSlot> =
		tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
			(0 until group.length).map { index ->
				val format: Format = group.getTrackFormat(index)
				AudioSlot(
					group,
					index,
					AudioPickCandidate(
						language = format.language ?: UNKNOWN_LANGUAGE,
						label = format.label.orEmpty(),
						isDefault = format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
						isCommentaryRole = format.roleFlags and COMMENTARY_ROLES != 0,
						channels = format.channelCount.takeIf { it != Format.NO_VALUE } ?: DEFAULT_CHANNELS,
						decodesNatively = decodesNatively(format),
						playable = group.isTrackSupported(index),
						isUnmixedLossless =
							isLosslessCodec(ExoFormatMapper.codecFamily(format.codecs, format.sampleMimeType)) && takesUnmixed(format),
					),
				)
			}
		}

	public fun subtitleTracks(tracks: Tracks): List<SubtitleTrack> =
		formatsOf(tracks, C.TRACK_TYPE_TEXT).mapIndexed { index, format ->
			SubtitleTrack(
				// Positional — see AudioTrack's identical id above.
				id = "text:$index",
				language = format.language ?: UNKNOWN_LANGUAGE,
				label = resolveSubtitleLabel(format.label, format.language),
				format = ExoFormatMapper.subtitleFormatOf(format.sampleMimeType, format.codecs),
				// Forced is a flag on the track rather than a separate one, and
				// a chrome that ignored it shows two identical-looking English
				// entries the viewer has to guess between.
				forced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
			).withDefault(format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0)
		}

	// The selected video format, or null when the engine is adapting. Null is
	// the honest answer for automatic: reporting whichever rung happens to be
	// playing would make a menu show a pinned selection the viewer never made.
	public fun selectedQuality(tracks: Tracks): QualityLevel? =
		qualitySlots(tracks)
			.filter { (group, index) -> group.isTrackSelected(index) }
			.singleOrNull()
			?.let { (group, index) ->
				qualityOf(group.getTrackFormat(index))?.markedFor(group.getTrackSupport(index))
			}

	// The selected audio and text tracks, by the same rule as video: one
	// selection means a pinned choice, none means the engine's default.
	public fun selectedAudioTrack(tracks: Tracks): AudioTrack? =
		selectedIndexOf(tracks, C.TRACK_TYPE_AUDIO)?.let { index -> audioTracks(tracks).getOrNull(index) }

	public fun selectedSubtitleTrack(tracks: Tracks): SubtitleTrack? =
		selectedIndexOf(tracks, C.TRACK_TYPE_TEXT)?.let { index -> subtitleTracks(tracks).getOrNull(index) }

	// The selected format's position within formatsOf(tracks, type) — not its
	// Format.id, which is not reliably unique (see AudioTrack.id's own doc).
	private fun selectedIndexOf(
		tracks: Tracks,
		type: Int,
	): Int? {
		val selected: Format =
			tracks.groups
				.filter { it.type == type }
				.flatMap(::selectedFormatsIn)
				.singleOrNull() ?: return null
		val index = formatsOf(tracks, type).indexOfFirst { it === selected }
		return index.takeIf { it >= 0 }
	}

	private fun selectedFormatsIn(group: Tracks.Group): List<Format> =
		(0 until group.length)
			.filter(group::isTrackSelected)
			.map(group::getTrackFormat)

	private fun formatsOf(
		tracks: Tracks,
		type: Int,
	): List<Format> =
		tracks.groups
			.filter { it.type == type }
			.flatMap { group -> (0 until group.length).map(group::getTrackFormat) }

	private fun qualityOf(format: Format): QualityLevel? {
		if (format.height == Format.NO_VALUE) return null

		return QualityLevel(
			height = format.height,
			// Peak first, average second. A ladder sorted by average puts a
			// variable-bitrate rung below a constant one it actually exceeds.
			bitrate =
				format.peakBitrate.takeIf { it != Format.NO_VALUE }
					?: format.averageBitrate.takeIf { it != Format.NO_VALUE }
					?: 0,
			codec = ExoFormatMapper.codecFamily(format.codecs, format.sampleMimeType),
			dynamicRange = ExoFormatMapper.dynamicRange(format.colorInfo?.colorTransfer),
			width = format.width.takeIf { it != Format.NO_VALUE },
			label = format.label,
		)
	}

	private const val DEFAULT_CHANNELS = 2
	private val BIT_DEPTHS: Map<Int, Int> =
		mapOf(C.ENCODING_PCM_16BIT to 16, C.ENCODING_PCM_24BIT to 24, C.ENCODING_PCM_32BIT to 32)
	private const val UNKNOWN_LANGUAGE = "und"
	private const val COMMENTARY_ROLES: Int = C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_VIDEO
}

internal fun PlayingLevel.inputFormat(
	tracks: Tracks,
	format: Format,
) {
	if (ExoTrackMapper.isKeyFrameOnly(format)) return
	val slots = ExoTrackMapper.qualitySlots(tracks)
	val formats = slots.map { (group, index) -> group.getTrackFormat(index) }
	val exact = formats.indexOf(format)
	// Media3 may add decoder details to the manifest format. Never choose between ambiguous rows.
	val index =
		if (exact >= 0) {
			exact
		} else {
			val candidates = formats.indices.filter { formats[it].matchesInput(format) }
			candidates.singleOrNull() ?: candidates.singleOrNull { formats[it].bitrate == format.bitrate }
		}
	if (index != null) seen(ExoTrackMapper.qualityLevels(tracks), index)
}

private fun Format.matchesInput(input: Format): Boolean {
	if (width != input.width || height != input.height) return false
	val sameType = sampleMimeType == input.sampleMimeType
	if (input.id == null) return sameType && bitrate == input.bitrate
	// Media3 keeps the HLS variant id even when the decoder reports the video bitrate instead of the playlist peak.
	val missingType = sampleMimeType == null || input.sampleMimeType == null
	return id == input.id && (sameType || missingType)
}

private fun QualityLevel.markedFor(support: Int): QualityLevel {
	val refusal: ReasonCode? =
		when (support) {
			C.FORMAT_HANDLED -> null
			C.FORMAT_EXCEEDS_CAPABILITIES -> ReasonCode.VIDEO_PROPERTY_UNSUPPORTED
			C.FORMAT_UNSUPPORTED_DRM -> ReasonCode.SOURCE_PROTECTED
			else -> ReasonCode.VIDEO_CODEC_MISSING
		}
	return copy(supported = refusal == null, refusal = refusal)
}

// The value-level half of the mapping, split from the Tracks-level half
// above along the seam that block already describes: these take a string or
// an integer rather than a Format, which is what makes them provable without
// an Android runtime.
internal object ExoFormatMapper {
	// The three decisions below take values rather than a Format on purpose.
	//
	// They are where this mapper is actually wrong or right, and a Format cannot
	// be built without an Android runtime — so testing them through one means
	// either a device or an emulated framework, for logic that is a string and
	// an integer. Taking the values directly is what makes them provable
	// anywhere, and the Format-shaped wrappers above are the thin part.

	// The transfer function, not the mime type. HDR10 and SDR are both HEVC and
	// differ only in how the samples are interpreted, so reading the codec to
	// decide the range gets it wrong on exactly the streams where it matters.
	internal fun dynamicRange(colorTransfer: Int?): DynamicRange =
		when (colorTransfer) {
			C.COLOR_TRANSFER_ST2084 -> DynamicRange.HDR10
			C.COLOR_TRANSFER_HLG -> DynamicRange.HDR10
			else -> DynamicRange.SDR
		}

	// "hvc1.2.4.L153.B0" is what a manifest carries and "hvc1" is what a
	// selection compares on. Keeping the profile would make the same rung
	// unmatchable across two manifests of the same film.
	internal fun codecFamily(
		codecs: String?,
		mimeType: String?,
	): String {
		val declared: String? = codecs?.substringBefore('.')?.takeIf { it.isNotBlank() }
		return declared ?: mimeFamilyOf(mimeType)
	}

	internal fun mimeFamilyOf(mimeType: String?): String =
		when (mimeType) {
			MimeTypes.VIDEO_H264 -> "avc1"
			MimeTypes.VIDEO_H265 -> "hvc1"
			MimeTypes.VIDEO_AV1 -> "av01"
			MimeTypes.AUDIO_AAC -> "mp4a"
			MimeTypes.AUDIO_OPUS -> "opus"
			MimeTypes.AUDIO_AC3 -> "ac-3"
			MimeTypes.AUDIO_E_AC3 -> "ec-3"
			"audio/x-flac" -> DecodeCodec.FLAC
			else -> mimeType?.substringAfter('/') ?: UNKNOWN_CODEC
		}

	// The language when there is no label, because a menu row with an empty
	// title is a row a viewer cannot choose. Blank counts as no label too —
	// HLS variants routinely carry NAME="" — a plain Elvis operator only
	// catches null.
	internal fun resolveLabel(
		label: String?,
		language: String?,
	): String =
		label?.takeIf { it.isNotBlank() }
			?: language?.takeIf { it.isNotBlank() }
			?: UNKNOWN_LANGUAGE

	// resolveSubtitleLabel/subtitleKindOf live in LanguageNames.kt (commonMain)
	// — shared with AppPlaylistItem's sidecar-track path, which hits the exact
	// same bare-kind-word ambiguity from the server's wire response rather
	// than from a Media3 Format.

	internal fun subtitleFormatOf(
		mimeType: String?,
		codecs: String? = null,
	): String =
		when (if (mimeType == MimeTypes.APPLICATION_MEDIA3_CUES) captionType(codecs) ?: mimeType else mimeType) {
			MimeTypes.APPLICATION_CEA608, MimeTypes.APPLICATION_MP4CEA608 -> "cea-608"
			MimeTypes.APPLICATION_CEA708 -> "cea-708"
			MimeTypes.TEXT_VTT -> "vtt"
			MimeTypes.APPLICATION_SUBRIP -> "srt"
			MimeTypes.TEXT_SSA -> "ass"
			MimeTypes.APPLICATION_TTML -> "ttml"
			MimeTypes.APPLICATION_PGS -> "pgs"
			else -> mimeType?.substringAfter('/') ?: "vtt"
		}

	// Media3 parses subtitles while it reads them and keeps the first type in the codecs field.
	private fun captionType(codecs: String?): String? =
		codecs?.takeIf { it == MimeTypes.APPLICATION_CEA608 || it == MimeTypes.APPLICATION_CEA708 }

	private const val UNKNOWN_LANGUAGE = "und"
	private const val UNKNOWN_CODEC = "unknown"
}
