// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.MeasuredFailure
import tv.nomercy.player.core.device.MeasuredMemory
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.StreamManifestLoadedPayload
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.LibMpvWithLog
import tv.nomercy.player.core.natives.libmpv.MPV_RENDER_API_TYPE_SW
import tv.nomercy.player.core.natives.libmpv.MpvEndFileReason
import tv.nomercy.player.core.natives.libmpv.MpvEventPump
import tv.nomercy.player.core.natives.libmpv.MpvHandle
import tv.nomercy.player.core.natives.libmpv.MpvRenderParamType
import tv.nomercy.player.core.natives.libmpv.MpvRenderParams
import tv.nomercy.player.core.natives.libmpv.ReleasableLibMpv
import tv.nomercy.player.core.player.RecoveryLimits
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

// Null on Android: only a desktop host answers for what mpv decodes.
internal expect val mpvDeviceHost: DeviceHost?

// mpv_error number from client.h: the file could not be opened or read.
private const val MPV_LOADING_FAILED: Int = -13

// How mpv decodes here. Empty on Android, where its own default stays.
internal expect val mpvDecodingOptions: Map<String, String>

private const val YES: String = "yes"

private const val NO: String = "no"

// One append per header: it takes the text as it is, so a comma in a value stays in it.
private fun LibMpv.sendHeaders(
	handle: MpvHandle,
	property: String,
	headers: Map<String, String>,
) {
	mpv_command(handle, arrayOf("change-list", property, "clr", "", null))
	for ((name, value) in headers) {
		mpv_command(handle, arrayOf("change-list", property, "append", "$name: $value", null))
	}
}

private const val POLL_MS: Long = 250L
private const val SHUTDOWN_POLLS: Long = 4L
private const val MILLIS_PER_SECOND: Double = 1000.0
private const val VOLUME_SCALE: Double = 100.0
private const val BITS_PER_BYTE: Double = 8.0

// mpv's booleans are the strings, and its pause property is read and written in six places.
private const val PAUSE: String = "pause"
private const val HEADER_FIELDS: String = "http-header-fields"
private const val DURATION: String = "duration"
private const val TIME_POSITION: String = "time-pos"
private const val BYTES_PER_PIXEL: Int = 4

// ~60 a second: asking more often than the display refreshes costs a memcpy, less often drops frames.
private const val FRAME_MS: Long = 16L

// No window system, no terminal, no OSD and no config file from the home directory.
private val HEADLESS_OPTIONS: List<Pair<String, String>> =
	listOf(
		// Not "null": the software render API draws only through "libmpv", else the picture stays black.
		"vo" to "libmpv",
		"terminal" to NO,
		"osc" to NO,
		"osd-level" to "0",
		"config" to NO,
		"load-scripts" to NO,
		"idle" to YES,
		"keep-open" to YES,
		// With no deadline an unreachable server never ends. Ten seconds still lets a slow LAN mount open.
		"network-timeout" to "10",
	)

private val RENDITION_PROPERTIES: List<String> =
	listOf(
		"edition-list/count",
		"editions",
		"current-edition",
		"track-list/count",
		"hls-bitrate",
		"video-params/w",
		"video-params/h",
		"file-format",
		"path",
	)

private fun missingPicture(hasDrawn: Boolean): EngineFailure {
	val failure = EngineFailure(CoreErrorCodes.DECODE_FATAL_ALL, 0, ReasonCode.MEASURED_BLACK_PICTURE)
	failure.part = Part.VIDEO_DECODER
	failure.isFromStart = !hasDrawn
	return failure
}

private fun softwareRender(
	size: Pair<Int, Int>,
	stride: Long,
	format: String,
	buffer: Memory,
): MpvRenderParams =
	MpvRenderParams()
		.ints(MpvRenderParamType.SW_SIZE, size.first, size.second)
		.string(MpvRenderParamType.SW_FORMAT, format)
		.size(MpvRenderParamType.SW_STRIDE, stride)
		.pointer(MpvRenderParamType.SW_POINTER, buffer)

internal fun StringEventBus.announce(
	message: String,
	failure: EngineFailure,
) {
	emit(BackendEvents.STREAM_ERROR, message)
	emit(CanonicalBackendEvent.ERROR, failure)
}

// Why the picture does not move, printed once per reason: the render loop asks sixty times a second.
private class RenderLog {
	private val told: MutableSet<String> = ConcurrentHashMap.newKeySet()

	fun report(reason: String) {
		if (told.add(reason)) println("[mpv-render] $reason")
	}
}

// Read once before the engine goes, so what was never asked for is known too.
private fun VideoBackend.rememberLastAnswers() {
	currentTime()
	duration()
	volume()
	playbackRate()
	buffered()
	bandwidthEstimate()
	videoSize()
	audioTracks()
	audioTrack()
	subtitleTracks()
	subtitleTrack()
	qualityLevels()
	quality()
}

/**
 * libmpv as a [VideoBackend].
 *
 * Everything here is a property on a string name, which is mpv's whole API and
 * the reason it can answer the one question libVLC 3 cannot: which rendition of
 * an HLS master to play. `edition` takes an assignment, so the quality menu
 * finally selects something instead of building a list nothing could act on.
 *
 * State is POLLED rather than pushed. A poll of six properties on a scheduled
 * executor produces the same canonical event spine, is the same shape as the
 * Android and Apple backends' own timer, and cannot wedge. The cost is a bounded
 * lateness — one poll interval — on `pause` and `ended`, which are also the two
 * the player above re-derives from its own state.
 *
 * Failure is PUSHED, and has to be. A stream that cannot be opened leaves every
 * property at the value it had before the load, so a poll reads a broken stream
 * and a slow one identically and the player above spins on both — which is what
 * an unreachable host actually looked like on screen. mpv states the reason once,
 * in `END_FILE`, so [MpvEventPump] reads that queue and nothing else from it.
 */
@Suppress("TooManyFunctions")
public class MpvVideoBackend internal constructor(
	library: LibMpv,
	witness: DecodingWitness? = mpvDeviceHost as? DecodingWitness,
	pictureWaitMs: Long? = mpvPictureWaitMs,
	private val watchesSilentFiles: Boolean = mpvWatchesSilentFiles,
) : VideoBackend,
	FrameSourceBackend,
	RecoveryLimited {
	public constructor() : this(LibMpv.load())

	private val bus = StringEventBus()
	private val playingLevel = PlayingLevel(bus)
	private var lastEdition: Int? = null

	private val mpv = ReleasableLibMpv(library)

	override val deviceHost: DeviceHost? get() = mpvDeviceHost

	override val reportsPlayingBeforeOutput: Boolean = true

	// Created eagerly, because a backend that cannot start is a backend the
	// caller must hear about at construction rather than at the first play.
	private val handle: MpvHandle = mpv.mpv_create() ?: error("mpv_create returned null")

	// No window, no terminal, no OSD. Constructing an engine must touch no
	// window system: the conformance gate runs headless, and a desktop client
	// attaches its own frame path afterwards.
	init {
		val options: List<Pair<String, String>> = HEADLESS_OPTIONS + mpvDecodingOptions.toList()
		for ((name, value) in options) mpv.mpv_set_option_string(handle, name, value)
		val started: Int = mpv.mpv_initialize(handle)
		require(started >= 0) { "libmpv would not initialise: ${mpv.mpv_error_string(started)}" }
		// Warnings carry why an open failed. A stand-in library in a test has no log.
		(library as? LibMpvWithLog)?.mpv_request_log_messages(handle, "warn")
	}

	private val poller: ScheduledExecutorService =
		Executors.newSingleThreadScheduledExecutor { runnable ->
			Thread(runnable, "nomercy-mpv-poll").apply { isDaemon = true }
		}

	// What the last poll saw, so a change can be told from a repeat. Every
	// canonical event is a TRANSITION, and emitting on each poll instead would
	// give a conformance runner a `pause` four times a second.
	private var lastTime: Double = -1.0
	private val changes = MpvPlaybackEvents(bus)

	@Volatile private var fileEvents = MpvFileEvents(bus, null)

	@Volatile
	private var announcedVideoSize: Boolean = false
	private var released: Boolean = false

	// The one thing the poll cannot see. Every property a failed open leaves
	// behind is the value it had before the load — duration zero, eof-reached
	// false, no picture — so a stream that is broken and a stream that is slow
	// are the same reading, and the player above spins on both. mpv says which
	// through END_FILE and nowhere else.
	private val events = MpvEventPump(mpv, handle, ::announceEndFile)

	// The last log line that named a cause. Written and read on the pump's thread only.
	private var loggedCause: MpvLogCause? = null

	// The file asked for last, so a failure without a line can ask its address.
	@Volatile private var opened: Pair<String, Map<String, String>>? = null

	// What the last load may send where. A second engine loaded beside this one takes it over.
	internal var loadGate: HeaderGate? = null
		private set

	private val firstAddress = MpvFirstAddress()

	private val decoding = MpvDecodingReport(::property, witness)

	private val chip =
		MpvChipFallback(
			set = { name, value -> mpv.mpv_set_property_string(handle, name, value) },
			command = { words -> mpv.mpv_command(handle, words) },
		)

	private val watching: MpvWatching =
		MpvWatching(::property, { picture.hasDrawn }) { event, payload ->
			if (chip.startsOverFor(payload)) forgetFile() else bus.emit(event, payload)
		}

	private val picture = MpvPictureWatch(::property, pictureWaitMs)

	@Volatile private var limits: () -> RecoveryLimits = ::RecoveryLimits

	private val opening =
		MpvLoadWatch(::property) { limits().silentPieceSeconds.takeIf { watchesSilentFiles } }

	override fun useRecoveryLimits(limits: () -> RecoveryLimits) {
		this.limits = limits
	}

	private fun startedOverOffChip(failure: MeasuredFailure?): Boolean =
		chip.takeOver(failure).also { isStartedOver -> if (isStartedOver) forgetFile() }

	private val signs = MpvSignTeller(bus, source = { opened }, position = ::currentTime, stop = ::stop)

	override val isLineAway: Boolean get() = signs.isLineAway

	private fun forgetFile() {
		playingLevel.restart()
		lastEdition = null
		signs.restart()
		watching.newSource()
		picture.newSource()
		opening.newSource()
	}

	override fun measuredMemory(memory: MeasuredMemory) {
		chip.memory = memory
	}

	private val openPlaylist = MpvOpenPlaylist(::followLive)

	private val liveBuffer =
		MpvLiveBuffer(::property) { name, value -> mpv.mpv_set_property_string(handle, name, value) }

	override fun setLiveSync(options: LiveSyncOptions) {
		liveBuffer.options = options
	}

	override fun isLive(): Boolean = openPlaylist.isOpen || isUnbounded(property(DURATION))

	private fun followLive() {
		liveBuffer.follow(openPlaylist.isOpen)
		bus.emit(CanonicalBackendEvent.LIVE)
	}

	init {
		poller.scheduleAtFixedRate(::poll, POLL_MS, POLL_MS, TimeUnit.MILLISECONDS)
		events.onLogLine = { prefix, text ->
			causeOfMpvLog(prefix, text)?.let { loggedCause = it }
			signs.heard(prefix, text)
		}
		events.onFreshFile = { loggedCause = null }
		events.start()
	}

	// An open that failed, told apart from the credits rolling. Only ERROR is an
	// error: STOP is this backend's own `stop()`, QUIT is shutdown, and REDIRECT
	// is mpv resolving a playlist — reporting any of those would put a failure
	// on screen every time an item changed.
	private fun announceEndFile(
		reason: Int,
		error: Int,
	) {
		if (released || reason != MpvEndFileReason.ERROR) return
		opening.settle()
		// A file that never loaded says nothing about the decoder.
		val isAnswered: Boolean =
			signs.endedAsEmptyPlaylist { mpv.mpv_error_string(error) } ||
				(error != MPV_LOADING_FAILED && startedOverOffChip(null))
		if (isAnswered) return
		val message: String = mpv.mpv_error_string(error)
		val source: Pair<String, Map<String, String>>? = opened
		val cause: MpvLogCause? =
			loggedCause
				?: source?.takeIf { error == MPV_LOADING_FAILED }?.let { probeMpvCause(it.first, it.second) }
		// Another file was asked for while the address was asked: this failure is not its failure.
		if (opened !== source) return
		bus.announce(message, mpvFailure(message, error, cause))
	}

	// ---- loading -----------------------------------------------------------

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		if (released) return
		openPlaylist.stop()
		val source = firstAddress.of(url, opts)?.takeUnless { released } ?: return
		bus.emit(BackendEvents.LOAD_START)
		val playable = openPlaylist.watch(source, opts)?.takeUnless { released } ?: return
		if (playable) {
			open(source.url, opts)
		} else {
			stop()
			bus.emit(CanonicalBackendEvent.ERROR, emptyPlaylistFailure())
		}
	}

	private fun open(
		address: String,
		opts: LoadOptions,
	) {
		forgetFile()

		// Headers before the file, because mpv reads them when it opens the
		// stream and setting them afterwards applies to the next one.
		loadGate = opts.headerGate
		val headers: Map<String, String> = opts.headersAt(address)
		mpv.sendHeaders(handle, HEADER_FIELDS, headers)

		// Paused unless asked otherwise, and the start position given to the
		// open rather than seeked to afterwards. A seek issued before the
		// demuxer is ready is dropped, silently, on every engine here.
		mpv.mpv_set_property_string(handle, PAUSE, if (opts.autoplay) NO else YES)
		mpv.mpv_set_property_string(handle, "start", (opts.startPositionMs / MILLIS_PER_SECOND).toString())

		announcedVideoSize = false
		opened = address to headers
		chip.load(address)
		fileEvents = MpvFileEvents(bus, address)
		mpv.mpv_command(handle, arrayOf("loadfile", address, "replace", null))
	}

	override suspend fun play() {
		mpv.mpv_set_property_string(handle, PAUSE, NO)
	}

	override fun pause() {
		mpv.mpv_set_property_string(handle, PAUSE, YES)
	}

	override fun stop() {
		firstAddress.drop()
		opening.settle()
		mpv.mpv_command(handle, arrayOf("stop", null))
		openPlaylist.stop()
	}

	// ---- the playhead ------------------------------------------------------

	override fun currentTime(): Double = number(TIME_POSITION) ?: 0.0

	override fun currentTime(seconds: Double) {
		mpv.mpv_command(handle, arrayOf("seek", seconds.toString(), "absolute", null))
	}

	override fun duration(): Double = number(DURATION)?.takeIf { it.isFinite() } ?: 0.0

	// mpv's own scale is 0..100 and this contract's is 0..1. One conversion,
	// here, rather than at every call site.
	override fun volume(): Float = ((number("volume") ?: 0.0) / VOLUME_SCALE).toFloat()

	override fun volume(value: Float) {
		mpv.mpv_set_property_string(handle, "volume", (value.coerceIn(0f, 1f) * VOLUME_SCALE).toString())
	}

	override fun mute() {
		mpv.mpv_set_property_string(handle, "mute", YES)
	}

	override fun unmute() {
		mpv.mpv_set_property_string(handle, "mute", NO)
	}

	/**
	 * The absolute timeline position the demuxer has read to.
	 *
	 * `demuxer-cache-time` is already absolute, which is what this contract
	 * asks for, so it is returned rather than added to the playhead. mpv
	 * reports no ranges, so the interface's range-walking default would read
	 * an empty list as nothing buffered — the same override libVLC and Media3
	 * need for the same reason.
	 */
	override fun buffered(): Double = number("demuxer-cache-time") ?: currentTime()

	override fun playbackRate(): Double = number("speed") ?: 1.0

	override fun playbackRate(rate: Double) {
		mpv.mpv_set_property_string(handle, "speed", rate.toString())
	}

	/**
	 * Replaces mpv's whole `af` (audio filter) chain.
	 *
	 * The seam [MpvDspGraph] drives: mpv exposes no raw-PCM tap comparable to
	 * libVLC's `amem` callback in its public client API, so the shared
	 * [tv.nomercy.player.core.ports.PcmEqualiser] this project's EQ math
	 * otherwise runs through cannot be wired in here. `af=lavfi=[...]` is the
	 * substitute — FFmpeg's own `equalizer` filter implements the identical
	 * RBJ-cookbook peaking transfer function [tv.nomercy.player.core.dsp.BiquadPeaking]
	 * does, so a band list translates to it without a second set of numbers.
	 */
	public fun setAudioFilter(af: String) {
		mpv.mpv_set_property_string(handle, "af", af)
	}

	/**
	 * What mpv measures the stream at, in bits per second.
	 *
	 * `cache-speed` is bytes per second over the last second of reading, and it
	 * is zero while the cache is full — which is honest: an engine that is not
	 * reading is not measuring, and a stale number would put an adaptation
	 * decision on a measurement that never happened.
	 */
	override fun bandwidthEstimate(): Int = ((number("cache-speed") ?: 0.0) * BITS_PER_BYTE).toInt().coerceAtLeast(0)

	override fun state(): BackendState =
		when {
			released -> BackendState.IDLE
			flag("eof-reached") -> BackendState.IDLE
			number(DURATION) == null && !isLive() -> BackendState.LOADING
			flag(PAUSE) -> BackendState.PAUSED
			flag("core-idle") -> BackendState.READY
			else -> BackendState.PLAYING
		}

	// ---- tracks ------------------------------------------------------------

	private val tracks = MpvTracks(::property)

	override fun audioTracks(): List<AudioTrack> = tracks.audio()

	override fun audioTrack(): AudioTrack? {
		val selected: String = property("aid") ?: return null
		return audioTracks().firstOrNull { track -> track.id == selected }
	}

	override fun audioTrack(track: AudioTrack) {
		mpv.mpv_set_property_string(handle, "aid", track.id)
	}

	override fun subtitleTracks(): List<SubtitleTrack> = tracks.subtitles()

	override fun subtitleTrack(): SubtitleTrack? {
		val selected: String = property("sid")?.takeIf { it != "no" } ?: return null
		return subtitleTracks().firstOrNull { track -> track.id == selected }
	}

	override fun subtitleTrack(track: SubtitleTrack?) {
		mpv.mpv_set_property_string(handle, "sid", track?.id ?: "no")
	}

	// ---- renditions --------------------------------------------------------

	/**
	 * Each HLS variant, as mpv reports it.
	 *
	 * This is the whole reason for the engine swap. mpv exposes the master
	 * playlist's variants as editions and takes an assignment to `edition`, so
	 * a menu built from them can select one. libVLC 3 has no such call: its
	 * `quality(level)` returned without doing anything, and the ladder had to be
	 * narrowed by rewriting the manifest and reopening the stream.
	 *
	 * Height and bitrate come out of the edition title, which is what mpv
	 * carries from the variant's own attributes. A title it cannot parse yields
	 * a rung with zeroes rather than no rung at all — a selectable stream the
	 * menu labels poorly beats a stream the viewer cannot reach.
	 */
	override fun qualityLevels(): List<QualityLevel> = tracks.renditions()

	override fun quality(): QualityLevel? = tracks.rendition()

	override fun quality(level: QualityLevel?): Unit = ladder.choose(level)

	// An edition switch can reset the demuxer. Never add a seek or cache flush for an upgrade.
	private fun selectEdition(level: QualityLevel?) {
		val index: Int = level?.let { wanted -> qualityLevels().indexOf(wanted) } ?: -1
		mpv.mpv_set_property_string(handle, "edition", if (index >= 0) index.toString() else "auto")
	}

	/**
	 * The space the picture is drawn in.
	 *
	 * Handed to the ladder rather than to mpv. mpv will play any rendition it is
	 * given at any surface size, so a pane smaller than the ladder is not an
	 * engine problem — it is a rung nobody should be paying for, which is
	 * exactly the decision [AdaptiveLadderDriver] makes. libVLC needed a reopen
	 * with a rewritten playlist for the same effect because it cannot be told
	 * which variant to take.
	 */
	override fun surfaceSize(
		widthPx: Int,
		heightPx: Int,
	) {
		ladder.surfaceSize(widthPx, heightPx)
	}

	/**
	 * Adaptation, which mpv does not do.
	 *
	 * mpv selects a variant exactly and then stays on it, so without this a
	 * stream opened on a good connection would sit on whichever rung it started
	 * with for the whole film. The driver is ticked from the same poll that
	 * produces the event spine — one clock, and no timer this class owns that a
	 * consumer cannot stop.
	 */
	public val ladder: AdaptiveLadderDriver = AdaptiveLadderDriver(this).apply { applyQuality = ::selectEdition }

	/**
	 * Where the picture goes, and the only thing that turns a decoding engine
	 * into a visible one.
	 *
	 * Software rendering rather than a native window. A native window on this
	 * desktop paints ABOVE everything the toolkit draws, so an embedded surface
	 * would put the picture over the transport bar with no z-order able to move
	 * it — the two are not in the same compositor. The same reason libVLC is
	 * driven through `vmem` here.
	 *
	 * Attached once, before anything plays. mpv picks its video output when it
	 * first opens a file, and a render context created after that moment
	 * renders the NEXT file rather than this one.
	 */
	override fun videoFrameSink(sink: VideoFrameSink) {
		if (released) return
		require(renderContext == null) { "a frame sink is attached once, before playback" }
		this.sink = sink

		val params = MpvRenderParams().string(MpvRenderParamType.API_TYPE, MPV_RENDER_API_TYPE_SW)
		val holder = PointerByReference()
		val created: Int = mpv.mpv_render_context_create(holder, handle, params.pack())
		require(created >= 0) { "libmpv would not create a software renderer: ${mpv.mpv_error_string(created)}" }

		renderParams = params
		renderContext = holder.value
		renderer.scheduleAtFixedRate(::renderFrame, 0L, FRAME_MS, TimeUnit.MILLISECONDS)
	}

	/**
	 * Every property that has anything to say about renditions, verbatim.
	 *
	 * For a failure message and for a person at a terminal. "No renditions" has
	 * several causes — the stream never opened, the demuxer exposes variants
	 * under a different name, the master was a media playlist all along — and
	 * they are indistinguishable from a count of zero.
	 */
	public fun describeRenditions(): String =
		RENDITION_PROPERTIES
			.joinToString(", ") { name -> "$name=${property(name)}" }

	// ---- events ------------------------------------------------------------

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	): Unit = bus.on(event, fn)

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	): Unit = bus.off(event, fn)

	/**
	 * Once the engine is released nothing else may touch the handle.
	 *
	 * The poller is stopped FIRST and waited for. A scheduled read landing after
	 * `mpv_terminate_destroy` is a use-after-free in native code, which on this
	 * platform is a process death with a stack naming none of this.
	 */
	override fun release() {
		if (released) return
		rememberLastAnswers()
		released = true
		renderer.shutdown()
		renderer.awaitTermination(POLL_MS * SHUTDOWN_POLLS, TimeUnit.MILLISECONDS)
		events.stop()
		openPlaylist.close()
		poller.shutdown()
		poller.awaitTermination(POLL_MS * SHUTDOWN_POLLS, TimeUnit.MILLISECONDS)
		mpv.shut {
			renderContext?.let(::mpv_render_context_free)
			mpv_terminate_destroy(handle)
		}
		renderContext = null
		renderParams = null
		bus.clear()
	}

	// ---- the poll ----------------------------------------------------------

	// Transitions only, in the order the media element emits them. Anything
	// thrown here would kill the executor's thread silently and stop every
	// event for the rest of the session, so the whole body is guarded.
	@Suppress("TooGenericExceptionCaught", "SwallowedException")
	private fun poll() {
		if (released) return
		try {
			announceMetadataOnce()
			val paused: Boolean = flag(PAUSE)
			changes.playState(paused)
			changes.stall(flag("paused-for-cache"), signs)
			val lost = signs.tellPending(openPlaylist.last, limits().missingPiecesInARow)
			if (lost != null) return endAtGap(lost)
			chip.saw(decoding.look(), number(TIME_POSITION))
			watching.look(nowMs())
			announceMissingPicture()
			// Stopped first, so a file that opens after all does not play behind the error.
			opening.failure(nowMs())?.let { failure ->
				stop()
				bus.announce("mpv could not open the file in time", failure)
			}
			fileEvents.subtitles(subtitleTracks())
			fileEvents.audio(audioTrack())
			announceTime()

			// Adaptation, on the same clock as the events. Only while something
			// is actually playing: ticking a stopped engine would pick a rung
			// from a measurement of nothing.
			if (!paused) ladder.tick()

			fileEvents.end(flag("eof-reached"))
		} catch (failure: RuntimeException) {
			bus.emit(BackendEvents.STREAM_ERROR, failure.message)
		}
	}

	private fun nowMs(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

	private fun endAtGap(lost: MpvSign.PieceLost) {
		val message = "Several pieces in a row are missing."
		val failure = lost.cause?.let { mpvFailure(message, MPV_LOADING_FAILED, it) } ?: missingEndFailure()
		failure.isFinal = true
		stop()
		signs.restart()
		bus.announce(message, failure)
	}

	// Without the chip first. The code is a whole one, so the player reports it instead of loading the
	// same file again each time the wait runs out.
	private fun announceMissingPicture() {
		if (sink == null || !picture.isMissing(nowMs())) return
		val reason: ReasonCode = ReasonCode.MEASURED_BLACK_PICTURE
		if (startedOverOffChip(MeasuredFailure("", reason, currentTime()))) return

		bus.announce("mpv showed no picture", missingPicture(picture.hasDrawn))
	}

	private fun announceMetadataOnce() {
		val duration: Double = duration()
		if (duration <= 0.0 && !isUnbounded(property(DURATION))) return
		fileEvents.announce(duration)
	}

	private fun announceTime() {
		val now = number(TIME_POSITION) ?: return
		if (now == lastTime) return
		lastTime = now
		if (changes.isPlaying) announceEdition()
		bus.emit(BackendEvents.TIME_UPDATE, now)
	}

	private fun announceEdition() {
		val edition = tracks.currentEdition() ?: return
		if (edition == lastEdition) return
		val levels = tracks.renditions()
		if (edition in levels.indices && levels[edition].height > 0) {
			lastEdition = edition
			playingLevel.seen(levels, edition)
		}
	}

	// ---- the picture -------------------------------------------------------

	private var sink: VideoFrameSink? = null
	private var renderContext: Pointer? = null
	private var renderParams: MpvRenderParams? = null

	// The buffer mpv draws into, reused. A fresh allocation per frame is eight
	// megabytes per 1080p frame handed to the collector twenty-four times a
	// second, which is what collapsed frame delivery the last time a desktop
	// path here allocated per frame.
	private var pixels: Memory? = null
	private var pixelWidth: Int = 0
	private var pixelHeight: Int = 0

	private val renderer: ScheduledExecutorService =
		Executors.newSingleThreadScheduledExecutor { runnable ->
			Thread(runnable, "nomercy-mpv-render").apply { isDaemon = true }
		}

	// One frame, at the size mpv says the video is.
	//
	// The SIZE comes from the engine rather than from the view: a render into a
	// buffer of the wrong shape is not an error mpv reports, it is a picture
	// with a diagonal tear that reads as a decoder fault. The view scales
	// afterwards, which it does for libVLC too.
	@Suppress("TooGenericExceptionCaught", "SwallowedException")
	private fun renderFrame() {
		val context: Pointer = renderContext ?: return
		val target: VideoFrameSink = sink ?: return
		if (released) return

		try {
			drawInto(context, target)
		} catch (failure: RuntimeException) {
			bus.emit(BackendEvents.STREAM_ERROR, failure.message)
		}
	}

	// dw and dh carry the pixel aspect; w and h are the stored pixels.
	override fun videoSize(): VideoSize? =
		VideoSize.of(
			width = number("video-params/dw")?.toInt() ?: 0,
			height = number("video-params/dh")?.toInt() ?: 0,
		)

	private fun drawInto(
		context: Pointer,
		target: VideoFrameSink,
	) {
		val (width: Int, height: Int) = videoSize() ?: return renderLog.report("no picture yet: mpv has no display size")

		val buffer: Memory = bufferFor(width, height, target)
		if (!announcedVideoSize) {
			announcedVideoSize = true
			bus.emit(CanonicalBackendEvent.VIDEO_SIZE)
		}
		val stride: Long = width.toLong() * BYTES_PER_PIXEL
		val params = softwareRender(width to height, stride, target.pixelOrder.mpvSwFormat, buffer)
		val drawn: Int = mpv.mpv_render_context_render(context, params.pack())
		if (drawn < 0) {
			return renderLog.report("render refused: ${mpv.mpv_error_string(drawn)} at ${width}x$height stride $stride")
		}

		target.display(buffer.getByteBuffer(0, buffer.size()))
		picture.drawn(nowMs())
	}

	private val renderLog = RenderLog()

	private fun bufferFor(
		width: Int,
		height: Int,
		target: VideoFrameSink,
	): Memory {
		val sameSize: Memory? = pixels?.takeIf { width == pixelWidth && height == pixelHeight }
		if (sameSize != null) return sameSize

		pixelWidth = width
		pixelHeight = height
		target.format(width, height)
		announcedVideoSize = false
		return Memory(width.toLong() * height * BYTES_PER_PIXEL).also { fresh -> pixels = fresh }
	}

	// ---- property helpers --------------------------------------------------

	internal fun property(name: String): String? = mpv.answer(handle, name)

	private fun number(name: String): Double? = property(name)?.toDoubleOrNull()

	private fun flag(name: String): Boolean = property(name) == YES
}

private class MpvPlaybackEvents(
	private val bus: StringEventBus,
) {
	private var lastPaused: Boolean? = null
	private var lastWaiting = false
	val isPlaying: Boolean get() = lastPaused == false

	fun playState(paused: Boolean) {
		if (lastPaused == paused) return
		lastPaused = paused
		bus.emit(if (paused) BackendEvents.PAUSE else BackendEvents.PLAY)
		if (!paused) bus.emit(BackendEvents.PLAYING)
	}

	fun stall(
		waiting: Boolean,
		signs: MpvSignTeller,
	) {
		if (waiting && !lastWaiting) bus.emit(BackendEvents.WAITING)
		if (!waiting && lastWaiting) {
			signs.dataCameBack()
			if (isPlaying) bus.emit(BackendEvents.PLAYING)
		}
		lastWaiting = waiting
	}
}

private class MpvFileEvents(
	private val bus: StringEventBus,
	private val address: String?,
) {
	private var lastDuration: Double? = null
	private var lastSubtitleTracks: List<SubtitleTrack> = emptyList()
	private var lastAudioTrack: AudioTrack? = null
	private var lastEnded = false

	fun subtitles(tracks: List<SubtitleTrack>) {
		if (tracks == lastSubtitleTracks) return
		lastSubtitleTracks = tracks
		bus.emit(CanonicalBackendEvent.SUBTITLE_TRACKS)
	}

	fun audio(playing: AudioTrack?) {
		if (playing == lastAudioTrack) return
		lastAudioTrack = playing
		bus.emit(CanonicalBackendEvent.AUDIO_SELECTION_APPLIED)
	}

	fun end(ended: Boolean) {
		if (ended && !lastEnded) bus.emit(BackendEvents.ENDED)
		lastEnded = ended
	}

	fun announce(duration: Double) {
		val previous = lastDuration
		if (previous != null && !CanonicalBackendEvent.isNewLength(previous, duration)) return
		lastDuration = duration
		if (previous != null) {
			bus.emit(CanonicalBackendEvent.DURATION_CHANGE)
			return
		}
		if (address != null && isMpvPlaylist(address)) {
			bus.emit(CanonicalBackendEvent.MANIFEST_LOADED, StreamManifestLoadedPayload(address))
		}
		if (duration == 0.0) bus.emit(CanonicalBackendEvent.LIVE)
		bus.emit(BackendEvents.LOADED_METADATA)
		bus.emit(BackendEvents.CAN_PLAY)
	}
}
