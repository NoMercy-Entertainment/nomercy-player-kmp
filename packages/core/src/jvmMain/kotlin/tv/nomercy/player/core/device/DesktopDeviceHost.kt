// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import tv.nomercy.player.core.ports.DecodedPicture
import tv.nomercy.player.core.ports.DecodingWitness
import java.util.concurrent.ConcurrentHashMap

/** The pixels of the main screen. */
internal data class DesktopScreenSize(
	val width: Int,
	val height: Int,
)

/** The one host of this computer: the player and the older profile read the same answers. */
internal val desktopDeviceHost: DesktopDeviceHost by lazy { DesktopDeviceHost() }

/** What a computer with mpv says about itself. */
internal class DesktopDeviceHost(
	private val system: DesktopSystem = machineSystem(),
	private val changePollMs: Long = tv.nomercy.player.core.ports.OUTPUT_POLL_MS,
	private val facts: () -> MpvFacts? = ::machineMpvFacts,
) : DeviceHost by UnaskedDeviceHost,
	DecodingWitness {
	// What mpv really used for a codec, size and depth, as the films of this session showed it.
	private val paths: MutableMap<DecodedPicture, String> = ConcurrentHashMap()

	override fun decoded(
		picture: DecodedPicture,
		path: String,
	) {
		paths[picture] = path
	}

	// Only an answer is kept: the library can arrive, and the driver load, after the first question.
	@Volatile private var mpvAnswer: MpvFacts? = null

	private val mpv: MpvFacts? get() = mpvAnswer ?: facts()?.also { mpvAnswer = it }

	@Volatile private var chipAnswer: Map<VideoCodec, Boolean>? = null

	override val name: String
		get() = "desktop/${System.getProperty("os.name")} ${System.getProperty("os.version")}/${mpv?.version ?: "no mpv"}"

	override val videoDecoders: VideoDecoderHost =
		object : PictureDecoderHost {
			override fun decoders(codec: VideoCodec): HostAnswer<List<VideoDecoderFacts>> = decodersOf(codec, path = null)

			override fun decoders(video: VideoFacts): HostAnswer<List<VideoDecoderFacts>> =
				decodersOf(video.codec, pathOf(video))
		}

	private fun pathOf(video: VideoFacts): String? {
		val codec: String = VIDEO_CODEC_NAMES[video.codec] ?: return null
		val depth: Int = video.bitDepth ?: return null
		return paths[DecodedPicture(codec, video.width, video.height, depth)]
	}

	private fun decodersOf(
		codec: VideoCodec,
		path: String?,
	): HostAnswer<List<VideoDecoderFacts>> {
		val facts: MpvFacts = mpv ?: return noAnswer()
		val wanted: String = VIDEO_CODEC_NAMES[codec] ?: return noAnswer()
		val found: List<MpvDecoder> = facts.decoders.filter { it.codec == wanted }
		val onBoard: HostAnswer<Boolean> = chipOnBoard(chip()?.get(codec))
		val isChip: HostAnswer<Boolean> = chipUse(path, facts.hardwareDecoding, onBoard)
		return HostAnswer.Known(found.map { videoDecoder(it, onBoard, isChip) }, decoderProof(wanted))
	}

	override val soundDecoders: SoundDecoderHost =
		object : SoundDecoderHost {
			override fun decoders(codec: SoundCodec): HostAnswer<List<SoundDecoderFacts>> {
				val facts: MpvFacts = mpv ?: return noAnswer()
				val wanted: String = SOUND_CODEC_NAMES[codec] ?: return noAnswer()
				val found: List<MpvDecoder> = facts.decoders.filter { it.codec.isSoundCodec(wanted) }
				return HostAnswer.Known(found.map { soundDecoder(it) }, decoderProof(wanted))
			}
		}

	// The picture reaches the app as 8-bit normal color, so no screen shows this player's film in HDR.
	override fun screen(): ScreenFacts =
		ScreenFacts(
			ranges = HostAnswer.Known(emptySet(), Proof.Asked("mpv render", "8-bit normal color")),
			mapsRange = HostAnswer.Known(true, Proof.Asked("mpv render", "brings HDR to normal color")),
		)

	override fun soundOutput(): SoundOutputFacts = soundFactsOf(system.soundOutput())

	// The screen's size and rate are only part of its name here: another mode counts as another screen.
	override fun outputNames(): OutputNames =
		OutputNames(
			screen = system.screen()?.let(::screenNameOf),
			sound = system.soundOutput()?.name,
		)

	// A desktop sends no message to a player without a window, so the outputs are asked again.
	override fun changes(): Flow<Unit> =
		flow {
			var seen = outputs()
			while (true) {
				delay(changePollMs)
				val now = outputs()
				if (now != seen) emit(Unit)
				seen = now
			}
		}.flowOn(Dispatchers.IO)

	private fun outputs(): Pair<DesktopScreen?, DesktopSoundOutput?> = system.screen() to system.soundOutput()

	private fun chip(): Map<VideoCodec, Boolean>? = chipAnswer ?: system.chip()?.also { chipAnswer = it }

	override fun containers(): HostAnswer<List<SourceContainer>> {
		val facts: MpvFacts = mpv ?: return noAnswer()
		val opened: List<SourceContainer> =
			CONTAINER_DEMUXERS.filterValues { it in facts.demuxers }.keys.toList()
		return HostAnswer.Known(opened, Proof.Asked("mpv demuxers", facts.demuxers.joinToString(",")))
	}

	// ffmpeg hands every stream of a container it opens to the decoders.
	override fun reads(
		container: SourceContainer,
		video: VideoCodec?,
		sound: SoundCodec?,
	): HostAnswer<Boolean> {
		val facts: MpvFacts = mpv ?: return noAnswer()
		val demuxer: String = CONTAINER_DEMUXERS[container] ?: return noAnswer()
		return HostAnswer.Known(demuxer in facts.demuxers, Proof.Asked("mpv demuxers", demuxer))
	}
}

internal fun desktopDecodeProfile(
	host: DeviceHost,
	screen: DesktopScreenSize,
): DeviceDecodeProfile {
	// What an older server was always told where mpv names no limit.
	val untold =
		UntoldLimits(
			profiles = OLDER_PROFILES,
			bitDepth = OLDER_BIT_DEPTH,
			frameRate = OLDER_FRAME_RATE,
			soundChannels = OLDER_SOUND_CHANNELS,
			picture = screen.width to screen.height,
		)
	val isHdr: Boolean =
		host
			.screen()
			.ranges
			.orNull()
			.orEmpty()
			.isNotEmpty()
	return DecodeProfileReader(host, untold).read().copy(supportsHdr = isHdr)
}

private fun noAnswer(): HostAnswer.NotKnown = HostAnswer.NotKnown(ReasonCode.SYSTEM_NO_ANSWER)

private fun decoderProof(codec: String): Proof = Proof.Asked("mpv decoder-list", codec)

private fun chipOnBoard(isThere: Boolean?): HostAnswer<Boolean> =
	if (isThere == null) {
		noAnswer()
	} else {
		HostAnswer.Known(isThere, Proof.Asked("system video decoder profiles", isThere.toString()))
	}

private fun screenNameOf(screen: DesktopScreen): String =
	listOfNotNull(
		screen.name,
		"${screen.width}x${screen.height}",
		"${screen.refreshHz} Hz".takeIf { screen.refreshHz > 0 },
		"HDR".takeIf { screen.isHdr },
	).joinToString(" ")

// The mix is what the system does now. What the output itself could take, nobody asked it.
private fun soundFactsOf(output: DesktopSoundOutput?): SoundOutputFacts {
	val asked: Proof = Proof.Asked("system sound output", "mix format")
	return SoundOutputFacts(
		type = output?.type ?: SoundOutputType.UNKNOWN,
		passthrough = noAnswer(),
		maxChannels = noAnswer(),
		sampleRatesHz = noAnswer(),
		bitPerfectRatesHz = noAnswer(),
		mixerRateHz = if (output == null) noAnswer() else HostAnswer.Known(output.mixRateHz, asked),
		mixChannels = if (output == null) noAnswer() else HostAnswer.Known(output.mixChannels, asked),
	)
}

// What played tells it. Before that, only a "no" is certain: no hardware decoding, or no chip for the codec.
private fun chipUse(
	path: String?,
	hardwareDecoding: String,
	onBoard: HostAnswer<Boolean>,
): HostAnswer<Boolean> =
	when {
		path != null -> HostAnswer.Known(path != "no", Proof.Asked("mpv hwdec-current", path))
		hardwareDecoding == "no" -> HostAnswer.Known(false, Proof.Asked("mpv hwdec", "no: decoded by the processor"))
		onBoard is HostAnswer.Known && !onBoard.value -> onBoard
		else -> noAnswer()
	}

private fun videoDecoder(
	decoder: MpvDecoder,
	onBoard: HostAnswer<Boolean>,
	isChip: HostAnswer<Boolean>,
): VideoDecoderFacts =
	VideoDecoderFacts(
		name = decoder.driver,
		hasChipOnBoard = onBoard,
		isChip = isChip,
		profiles = noAnswer(),
		bitDepths = noAnswer(),
		chroma = noAnswer(),
		hdrVersions = noAnswer(),
		maxLevel = noAnswer(),
		maxBitrate = noAnswer(),
		playsInterlaced = noAnswer(),
		limits = UntoldPicture,
		takesEveryForm = true,
	)

private object UntoldPicture : PictureLimits {
	override fun longestSide(isPortrait: Boolean): HostAnswer<Int> = noAnswer()

	override fun frameRate(): HostAnswer<Double> = noAnswer()

	override fun pace(
		width: Int,
		height: Int,
		frameRate: Double,
	): HostAnswer<DecoderPace> = noAnswer()
}

private fun soundDecoder(decoder: MpvDecoder): SoundDecoderFacts =
	SoundDecoderFacts(
		name = decoder.driver,
		versions = noAnswer(),
		maxChannels = noAnswer(),
		sampleRatesHz = noAnswer(),
		maxBitDepth = noAnswer(),
		takesEveryForm = true,
	)

// ffmpeg has one PCM codec per sample shape: pcm_s16le, pcm_bluray and so on.
private fun String.isSoundCodec(wanted: String): Boolean =
	if (wanted == PCM_FAMILY) startsWith(PCM_FAMILY) else this == wanted

private const val PCM_FAMILY: String = "pcm_"

private val VIDEO_CODEC_NAMES: Map<VideoCodec, String> =
	mapOf(
		VideoCodec.AV1 to "av1",
		VideoCodec.H265 to "hevc",
		VideoCodec.VP9 to "vp9",
		VideoCodec.H264 to "h264",
		VideoCodec.VP8 to "vp8",
		VideoCodec.VVC to "vvc",
		VideoCodec.MPEG2 to "mpeg2video",
		VideoCodec.VC1 to "vc1",
		VideoCodec.MPEG4 to "mpeg4",
		VideoCodec.H263 to "h263",
		VideoCodec.PRORES to "prores",
	)

private val SOUND_CODEC_NAMES: Map<SoundCodec, String> =
	mapOf(
		SoundCodec.AAC to "aac",
		SoundCodec.FLAC to "flac",
		SoundCodec.OPUS to "opus",
		SoundCodec.AC3 to "ac3",
		SoundCodec.EAC3 to "eac3",
		SoundCodec.MP3 to "mp3",
		SoundCodec.VORBIS to "vorbis",
		SoundCodec.TRUEHD to "truehd",
		SoundCodec.DTS to "dts",
		SoundCodec.ALAC to "alac",
		SoundCodec.PCM to PCM_FAMILY,
		SoundCodec.MP2 to "mp2",
		SoundCodec.AC4 to "ac4",
		SoundCodec.MPEGH to "mpegh_3d_audio",
		SoundCodec.IAMF to "iamf",
		SoundCodec.WMA to "wmav2",
	)

private val CONTAINER_DEMUXERS: Map<SourceContainer, String> =
	mapOf(
		SourceContainer.HLS_TS to "hls",
		SourceContainer.HLS_FMP4 to "hls",
		SourceContainer.DASH to "dash",
		SourceContainer.MP4 to "mp4",
		SourceContainer.MOV to "mov",
		SourceContainer.MKV to "matroska",
		SourceContainer.WEBM to "webm",
		SourceContainer.TS to "mpegts",
		SourceContainer.M2TS to "mpegts",
		SourceContainer.AVI to "avi",
		SourceContainer.FLV to "flv",
		SourceContainer.ASF to "asf",
		SourceContainer.OGG to "ogg",
		SourceContainer.MPEG_PS to "mpeg",
		SourceContainer.MP3 to "mp3",
		SourceContainer.FLAC to "flac",
		SourceContainer.M4A to "mp4",
		SourceContainer.WAV to "wav",
		SourceContainer.MKA to "matroska",
	)

private val OLDER_PROFILES: Map<VideoCodec, List<String>> =
	mapOf(
		VideoCodec.H264 to
			listOf(VideoProfileName.BASELINE, VideoProfileName.MAIN, VideoProfileName.HIGH, VideoProfileName.HIGH10),
		VideoCodec.H265 to listOf(VideoProfileName.MAIN, VideoProfileName.MAIN10),
		VideoCodec.AV1 to listOf(VideoProfileName.MAIN, VideoProfileName.MAIN10),
		// VP9 names its profiles by number, not by the words the other codecs share.
		VideoCodec.VP9 to listOf("profile0", "profile2"),
	)

private const val OLDER_BIT_DEPTH: Int = 12
private const val OLDER_FRAME_RATE: Int = 120
private const val OLDER_SOUND_CHANNELS: Int = 8
