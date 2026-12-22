package tv.nomercy.player.video.ass

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.nomercy.libass.AssetKind
import tv.nomercy.libass.Failure
import tv.nomercy.libass.FontSources
import tv.nomercy.libass.LibassEngine
import tv.nomercy.libass.RendererError
import tv.nomercy.libass.TrackInput
import tv.nomercy.libass.TrackSource
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.ass.fonts.TwoTierFontCache
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.subtitles.AssRenderer

/** The UI uses the same native renderer for its existing frame clock. */
public class AssSubtitlesPlugin(
	private val renderer: AssRenderer,
	cache: TwoTierFontCache? = null,
) : Plugin<SubtitleOptions>() {
	override val manifest: PluginManifest =
		object : PluginManifest {
			override val id: String = "ass-subtitles"
			override val version: String = "0.17.5-3"
		}

	/** Called on the subtitle worker after a track or font change, including while paused. */
	@kotlin.concurrent.Volatile
	public var onFrameInvalidated: (() -> Unit)? = null

	internal var dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
	private val worker by lazy { CoroutineScope(SupervisorJob() + dispatcher) }
	private var loading: Job? = null

	@kotlin.concurrent.Volatile
	private var disposed = false
	private var unsubscribe: (() -> Unit)? = null
	private val engine =
		LibassEngine(renderer, cache) { url, kind ->
			val response = fetch(url)
			check(response.status in 200..299) { "HTTP ${response.status}" }
			response.bytes ?: run {
				if (kind == AssetKind.Font && response.body.trimStart().firstOrNull() !in listOf('[', '{')) {
					throw RendererError(Failure.FONT_UNREADABLE)
				}
				response.body.encodeToByteArray()
			}
		}

	@kotlin.concurrent.Volatile
	private var current: String? = null

	@kotlin.concurrent.Volatile
	private var exhausted: String? = null
	private var available = emptyList<SubtitleTrack>()
	private var currentFonts = FontSources()
	public val loadedFonts: List<String> get() = engine.loadedFonts

	public fun subtitle(): String? = current

	public fun renderer(): AssRenderer = renderer

	public fun fonts(): List<String> = loadedFonts

	override fun use() {
		unsubscribe =
			engine.on { error ->
				val failure = error.failure
				report(failure.code, failure.suggestion, Severity.fromToken(failure.severity), error)
			}
		// A list update only changes how the next selection index resolves.
		// Core sends the active selection after adopting each item's files.
		on(CoreEvents.Subtitles) { payload ->
			available = payload.tracks.filterIsInstance<SubtitleTrack>()
		}
		on(CoreEvents.Subtitle) { payload ->
			select(payload.track?.let { available.getOrNull(it.toInt()) ?: selectedSubtitle() })
		}
		selectedSubtitle()?.let(::select)
	}

	private fun select(track: SubtitleTrack?) {
		if (disposed) return
		val formats = setOf("ass", "ssa")
		val url =
			track?.url?.takeIf {
				val extension =
					it
						.substringBefore('?')
						.substringBefore('#')
						.substringAfterLast('.')
						.lowercase()
				track.format.lowercase() in formats || extension in formats
			}
		if (url != null && url == exhausted) return
		exhausted = null
		val entry = if (url == null) null else item() as? VideoPlaylistItem
		val sources = FontSources(entry?.fontManifestUrl, entry?.fontUrls.orEmpty())
		if (current == url && currentFonts == sources) return
		current = url
		currentFonts = sources
		loading?.cancel()
		loading =
			worker.launch {
				if (url == null) clearRenderer() else install(url, sources)
			}
	}

	public suspend fun subtitle(url: String?) {
		if (url == null) clear() else load(url, null)
	}

	private suspend fun clearRenderer() {
		engine.clearTrack()
		onFrameInvalidated?.invoke()
	}

	public suspend fun clear() {
		exhausted = null
		current = null
		currentFonts = FontSources()
		loading?.cancel()
		withContext(dispatcher) { clearRenderer() }
	}

	public suspend fun load(
		subtitleUrl: String,
		fontManifestUrl: String?,
	): Boolean {
		if (disposed || subtitleUrl == exhausted) return false
		exhausted = null
		current = subtitleUrl
		val sources = FontSources(fontManifestUrl)
		currentFonts = sources
		loading?.cancel()
		return withContext(dispatcher) { install(subtitleUrl, sources) }
	}

	private suspend fun install(
		url: String,
		sources: FontSources,
	): Boolean {
		if (current != url || currentFonts != sources || disposed) return false
		return try {
			engine.loadTrack(TrackInput(url, TrackSource.Url(url), sources))
			true
		} catch (error: RendererError) {
			if (current == url && currentFonts == sources && error.failure != Failure.TRACK_SUPERSEDED) {
				if (error.failure == Failure.ENGINE_OUT_OF_MEMORY) exhausted = url
				current = null
			}
			false
		} finally {
			if (!disposed && (current == null || current == url)) onFrameInvalidated?.invoke()
		}
	}

	public suspend fun addFontLate(
		fileName: String,
		data: ByteArray,
	) {
		withContext(dispatcher) {
			engine.addFontLate(fileName, data)
			onFrameInvalidated?.invoke()
		}
	}

	override fun dispose() {
		if (disposed) return
		disposed = true
		onFrameInvalidated = null
		current = null
		loading?.cancel()
		worker.launch {
			unsubscribe?.invoke()
			try {
				engine.close()
			} finally {
				worker.cancel()
			}
		}
	}
}

public class SubtitleOptions
