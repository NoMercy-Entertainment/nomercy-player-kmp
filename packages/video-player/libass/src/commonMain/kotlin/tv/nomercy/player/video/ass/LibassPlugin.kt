package tv.nomercy.player.video.ass

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import tv.nomercy.libass.Failure
import tv.nomercy.libass.FontSources
import tv.nomercy.libass.LibassEngine
import tv.nomercy.libass.RendererError
import tv.nomercy.libass.TrackInput
import tv.nomercy.libass.AssetKind
import tv.nomercy.player.video.ass.fonts.TwoTierFontCache
import tv.nomercy.libass.TrackSource
import tv.nomercy.player.core.errors.Severity
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.subtitles.AssRenderer

/** The UI uses the same native renderer for its existing frame clock. */
public class LibassPlugin(
    private val renderer: AssRenderer,
    cache: TwoTierFontCache? = null,
) : Plugin<SubtitleOptions>() {
    override val manifest: PluginManifest = object : PluginManifest {
        override val id: String = "libass"
        override val version: String = "0.17.5-3"
    }

    internal var dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val worker by lazy { CoroutineScope(SupervisorJob() + dispatcher) }
    private var loading: Job? = null
    @kotlin.concurrent.Volatile
    private var disposed = false
    private var unsubscribe: (() -> Unit)? = null
    private val engine = LibassEngine(renderer, cache) { url, kind ->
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
    private var available = emptyList<SubtitleTrack>()
    private var currentManifest: String? = null
    public val loadedFonts: List<String> get() = engine.loadedFonts
    public fun subtitle(): String? = current
    public fun renderer(): AssRenderer = renderer
    public fun fonts(): List<String> = loadedFonts

    override fun use() {
        unsubscribe = engine.on { error ->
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
        val url = track?.url?.takeIf {
            val extension = it.substringBefore('?').substringBefore('#').substringAfterLast('.').lowercase()
            track.format.lowercase() in formats || extension in formats
        }
        val manifest = if (url == null) null else (item() as? VideoPlaylistItem)?.fontManifestUrl
        if (current == url && currentManifest == manifest) return
        current = url
        currentManifest = manifest
        loading?.cancel()
        loading = worker.launch {
            if (url == null) engine.clearTrack() else install(url, manifest)
        }
    }

    public suspend fun subtitle(url: String?) {
        if (url == null) clear() else load(url, null)
    }

    public suspend fun clear() {
        current = null
        currentManifest = null
        loading?.cancel()
        withContext(dispatcher) { engine.clearTrack() }
    }

    public suspend fun load(subtitleUrl: String, fontManifestUrl: String?): Boolean {
        if (disposed) return false
        current = subtitleUrl
        currentManifest = fontManifestUrl
        loading?.cancel()
        return withContext(dispatcher) { install(subtitleUrl, fontManifestUrl) }
    }

    private suspend fun install(url: String, manifest: String?): Boolean {
        if (current != url || disposed) return false
        return try {
            engine.loadTrack(TrackInput(url, TrackSource.Url(url), FontSources(manifestUrl = manifest)))
            true
        } catch (error: RendererError) {
            if (current == url && error.failure != Failure.TRACK_SUPERSEDED) {
                current = null
            }
            false
        }
    }

    public suspend fun addFontLate(fileName: String, data: ByteArray) {
        withContext(dispatcher) { engine.addFontLate(fileName, data) }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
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
