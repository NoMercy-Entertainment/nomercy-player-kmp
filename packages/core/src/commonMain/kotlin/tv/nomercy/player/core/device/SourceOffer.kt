// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

/** Best picture for the bitrate first: the order in which equal pictures are chosen. */
public enum class VideoCodec(
	public val id: String,
) {
	AV1("Av1"),
	H265("H265"),
	VP9("Vp9"),
	H264("H264"),
	VP8("Vp8"),
	VVC("Vvc"),
	MPEG2("Mpeg2"),
	VC1("Vc1"),
	MPEG4("Mpeg4"),
	H263("H263"),
	PRORES("ProRes"),
	OTHER("Other"),
}

public enum class SoundCodec(
	public val id: String,
) {
	AAC("Aac"),
	FLAC("Flac"),
	OPUS("Opus"),
	AC3("Ac3"),
	EAC3("Eac3"),
	MP3("Mp3"),
	VORBIS("Vorbis"),
	TRUEHD("TrueHd"),
	DTS("Dts"),
	ALAC("Alac"),
	PCM("Pcm"),
	MP2("Mp2"),
	AC4("Ac4"),
	MPEGH("MpegH"),
	IAMF("Iamf"),
	WMA("Wma"),
	OTHER("Other"),
}

public enum class SourceContainer(
	public val id: String,
) {
	HLS_TS("hls_ts"),
	HLS_FMP4("hls_fmp4"),
	DASH("dash"),
	MP4("mp4"),
	MOV("mov"),
	MKV("mkv"),
	WEBM("webm"),
	TS("ts"),
	M2TS("m2ts"),
	AVI("avi"),
	FLV("flv"),
	ASF("asf"),
	OGG("ogg"),
	MPEG_PS("mpeg_ps"),
	MP3("mp3"),
	FLAC("flac"),
	M4A("m4a"),
	WAV("wav"),
	MKA("mka"),
	OTHER("other"),
}

public enum class VideoRange(
	public val id: String,
) {
	SDR("sdr"),
	HDR10("hdr10"),
	HDR10_PLUS("hdr10plus"),
	HLG("hlg"),
	DOLBY_VISION("dolbyvision"),
}

public enum class Chroma(
	public val id: String,
) {
	YUV420("420"),
	YUV422("422"),
	YUV444("444"),
}

/** The picture of a source. A null is a fact the server does not know, or one that is not judged. */
public data class VideoFacts(
	val codec: VideoCodec,
	val width: Int,
	val height: Int,
	val frameRate: Double? = null,
	val bitDepth: Int? = null,
	val range: VideoRange? = null,
	/** Null only when the server says it does not know it. */
	val chroma: Chroma? = Chroma.YUV420,
	/** Null only when the server says it does not know it. */
	@get:Deprecated("Use interlaced", ReplaceWith("interlaced"))
	val isInterlaced: Boolean? = false,
	/** The Dolby Vision profile: 5, 7, 8.1, 8.4 or 10. */
	val hdrVersion: String? = null,
	val codecTag: String? = null,
	val profile: String? = null,
	val level: String? = null,
	/** In bits per second, picture only. */
	val bitrate: Int? = null,
) {
	public val interlaced: Boolean? = isInterlaced

	public constructor(
		interlaced: Boolean?,
		codec: VideoCodec,
		width: Int,
		height: Int,
		frameRate: Double? = null,
	) : this(codec, width, height, frameRate, isInterlaced = interlaced)
}

/** One sound track of a source. A null is not judged, except [channels]: that is not known. */
public data class SoundFacts(
	val codec: SoundCodec,
	val channels: Int? = null,
	/** lc, he, he_v2, xhe, joc, atmos, core, hra, hd_ma or x. */
	val version: String? = null,
	@get:Deprecated("Use sampleRate", ReplaceWith("sampleRate"))
	val sampleRateHz: Int? = null,
	val bitDepth: Int? = null,
	/** ISO 639-2. */
	val language: String? = null,
) {
	public val sampleRate: Int? = sampleRateHz

	public constructor(
		sampleRate: Int?,
		codec: SoundCodec,
		channels: Int? = null,
		bitDepth: Int? = null,
		language: String? = null,
	) : this(codec, channels, sampleRateHz = sampleRate, bitDepth = bitDepth, language = language)
}

/** Something that can be judged and chosen. */
public sealed interface PlayableSource {
	public val id: String
	public val container: SourceContainer

	/** In bits per second, picture and sound. Null: the line is not judged. */
	public val bitrate: Int?
	public val video: VideoFacts?

	/** In the order of the file. Empty means there is no sound. */
	public val sound: List<SoundFacts>

	/** The file it comes from, when that is another file of the same film than the item's own. */
	public val fileId: String?
}

/** A file or playlist variant that exists. */
public data class SourceVersion(
	override val id: String,
	val url: String,
	override val container: SourceContainer,
	override val bitrate: Int? = null,
	override val video: VideoFacts? = null,
	override val sound: List<SoundFacts> = emptyList(),
	val variantUri: String? = null,
	override val fileId: String? = null,
) : PlayableSource

public enum class SourceAction(
	public val id: String,
) {
	COPY("copy"),
	ENCODE("encode"),
}

/** Something a server can make now, on request. */
public data class RequestableSource(
	override val id: String,
	override val container: SourceContainer,
	val videoAction: SourceAction,
	val soundAction: SourceAction,
	override val bitrate: Int? = null,
	override val video: VideoFacts? = null,
	override val sound: List<SoundFacts> = emptyList(),
	/** The server makes it slower than it plays. */
	val isSlow: Boolean = false,
	override val fileId: String? = null,
) : PlayableSource

public data class SourceOffer(
	val id: String,
	val versions: List<SourceVersion>,
	val targets: List<RequestableSource>,
)

/** Why the version with the best picture was not played. */
public data class RefusedBecause(
	/** Null: nothing proves which part it is. */
	val part: Part?,
	val reason: ReasonCode,
	val property: String? = null,
)

public data class SourceRequest(
	val offerId: String,
	val target: RequestableSource,
	val startSeconds: Double,
	val because: RefusedBecause? = null,
)

public sealed interface SourceAnswer {
	public data class Ready(
		val url: String,
		val seek: suspend (Double) -> Unit,
		val release: suspend () -> Unit,
	) : SourceAnswer

	/** [offer] is a fresh one, when the target can no longer be made. */
	public data class Refused(
		val reason: ReasonCode,
		val offer: SourceOffer?,
	) : SourceAnswer
}

/** The app's side: it knows the server, this library does not. */
public fun interface SourceRequester {
	public suspend fun request(request: SourceRequest): SourceAnswer
}
