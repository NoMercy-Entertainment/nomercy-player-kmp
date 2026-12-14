// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.Job
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleStyle
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugin.PluginOptionField
import tv.nomercy.player.core.ports.AudioTrack
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.QualityMode
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.core.ports.subtitleKindOf
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoEvents
import tv.nomercy.player.video.preferFullVariant

// What the viewer chose last time, applied to what they are watching now.
//
// The web carries this in its testbed with a note that it belongs in the kit.
// Native has no equivalent deferral to inherit, so it lands here: every method
// it needs is on NMVideoPlayer, and a consumer who wants their subtitle
// language to survive a restart should not have to write the same forty lines.
//
// Selection is by DESCRIPTOR, never by index. The web restores "subtitle track
// 2" and the native ladder is filtered by device capability, so position two in
// one list is a different track in the other — restoring an index would quietly
// give a viewer the wrong language on the device that filtered hardest. What is
// stored is the language, and what is restored is the track that has it.
// Above the function threshold on purpose. Each preference is a pair — save it
// when the viewer picks, restore it when a list appears — and there are style,
// volume, mute, subtitle, audio and quality. Merging any two of them would put
// two unrelated preferences in one body, which is the thing the threshold
// exists to prevent.
@Suppress("TooManyFunctions")
public open class VideoPreferencesPlugin(
    private val player: NMVideoPlayer,
    opts: VideoPreferencesOptions = VideoPreferencesOptions(),
) : Plugin<VideoPreferencesOptions>() {
    public companion object Manifest : PluginManifest {
        override val id: String = "video-preferences"
        override val version: String = "1.0.0"
    }

    override val manifest: PluginManifest get() = Manifest

    // Held rather than fixed: turning a restore off has to be something the
    // plugin reads on the next item, not a control that moves and does nothing.
    private var opts: VideoPreferencesOptions = opts

    override val options: VideoPreferencesOptions get() = opts

    override fun optionFields(): List<PluginOptionField> =
        listOf(
            PluginOptionField.Toggle(
                key = "restoreSubtitle",
                label = "Restore subtitle",
                value = opts.restoreSubtitle,
                apply = { on -> opts = opts.copy(restoreSubtitle = on) },
            ),
            PluginOptionField.Toggle(
                key = "restoreAudio",
                label = "Restore audio track",
                value = opts.restoreAudio,
                apply = { on -> opts = opts.copy(restoreAudio = on) },
            ),
            PluginOptionField.Toggle(
                key = "restoreQuality",
                label = "Restore quality",
                value = opts.restoreQuality,
                apply = { on -> opts = opts.copy(restoreQuality = on) },
            ),
            PluginOptionField.Toggle(
                key = "restoreVolume",
                label = "Restore volume",
                value = opts.restoreVolume,
                apply = { on -> opts = opts.copy(restoreVolume = on) },
            ),
            PluginOptionField.Toggle(
                key = "restoreSubtitleStyle",
                label = "Restore subtitle style",
                value = opts.restoreSubtitleStyle,
                apply = { on -> opts = opts.copy(restoreSubtitleStyle = on) },
            ),
        )

    private val store: VideoPreferencesStore get() = VideoPreferencesStore(storage)

    override fun use() {
        on(CoreEvents.SubtitleStyle) { style -> remember { store.saveStyle(style) } }
        on(CoreEvents.Volume) { change -> remember { store.saveVolume(change.level) } }
        on(CoreEvents.Mute) { change -> remember { store.saveMuted(change.muted) } }

        // The player is read at event time rather than the payload resolved.
        //
        // Both payloads carry an index into a list the player already holds, and
        // asking the player which track is selected cannot disagree with the
        // player. Resolving the index here would be a second answer to a
        // question that already has one.
        // Saved on every selection, with no window and no guard, except two.
        //
        // `subtitle` and `audioTrack` are emitted by the SETTER and by nothing
        // else — an engine settling on the file's own default does not fire
        // them, so no window is needed for that. But the player's own default
        // pick (`applyDefaultTracks`) goes through the same setter, so it
        // arrives like a tap. For captions it is skipped while it runs: a default
        // that landed on a sign track was saved as the viewer's choice and then
        // restored on every episode. The other skip is the plugin's own restore.
        // The track the event NAMES, not the one the engine currently reports.
        // A selection reaches the engine asynchronously, so reading the current
        // track here answers with the language being replaced — and the list
        // announcement that follows the switch then restores it.
        on(CoreEvents.Subtitle) { payload ->
            if (!applying && !player.selectingDefaults) {
                remember { saveSubtitlePick(payload.track) }
            }
        }
        on(CoreEvents.AudioTrack) { payload ->
            if (!applying) {
                remember { writeAudio(trackAt(player.audioTracks(), payload.id)?.language) }
            }
        }

        // The viewer's choice, not the ladder's. `quality:requested` fires on an
        // explicit pick; a level-switch event would persist whatever ABR landed
        // on and drag the viewer out of Auto on the next load without them ever
        // having left it.
        // The rung the event NAMES: the engine applies a pick later, so reading
        // it back here stores the previous rung and the next restore undoes the pick.
        // A rung the ladder does not hold is refused: the engine falls back to
        // Auto, and saving that would replace the pick the viewer last had.
        on(VideoEvents.QualityRequested) { request ->
            val level: QualityLevel? = trackAt(player.qualityLevels(), request.level?.toDouble())
            val askedForRung: Boolean = request.level != null || player.qualityMode() == QualityMode.MANUAL
            val isChoice: Boolean = level != null || !askedForRung
            if (isChoice && !applying) {
                remember { store.saveQuality(chosenQuality(level)) }
            }
        }

        installRestores()
    }

    // What a new item owes, and where each debt is paid. Its own function
    // because the two halves answer different questions: the block above
    // records a viewer's choice, this one reinstates it.
    private fun installRestores() {
        // Records what is owed and restores nothing: the cursor moves while the
        // outgoing item is still loaded, so the engine still answers with ITS
        // track list.
        on(CoreEvents.Item) {
            audioPending = true
            subtitlePending = true
        }
        // A list's ANNOUNCEMENT answers the want, because it is also when the
        // engine has finished choosing for itself. Anything applied earlier is
        // overwritten by the dub the new file declares.
        on(CoreEvents.Subtitles) { remember { answerSubtitle() } }
        on(VideoEvents.AudioTracks) { remember { answerAudio() } }
        // The ladder, for the same reason: it is parsed after the source loads.
        on(VideoEvents.Levels) { remember { restoreQuality() } }
        on(CoreEvents.MediaReady) { remember { restoreWhatIsOwed() } }
        on(CoreEvents.Time) {
            if (audioPending || subtitlePending) remember { restoreWhatIsOwed() }
        }

        remember {
            applyStyle()
            applyVolume()
            restore()
        }
    }

    // The caption the event NAMES, resolved against the list the player holds.
    private suspend fun saveSubtitlePick(index: Double?) {
        val track: SubtitleTrack? = trackAt(player.subtitles(), index)
        store.saveSubtitle(
            track?.let {
                SavedSubtitle(
                    language = it.language,
                    kind = subtitleKindOf(it.label),
                    format = it.format,
                    explicit = true,
                )
            },
        )
    }

    /**
     * The audio language the viewer last chose, before any track list exists.
     *
     * A server that transcodes on demand decides which rendition it marks
     * default, and it decides that when the SESSION opens — before the player
     * has a list to restore against. A consumer asking for that session has to
     * be able to say which language, or the choice is made for it and the
     * restore is left correcting an item that opened in the wrong one.
     */
    public suspend fun savedAudioLanguage(): String? = readAudio()

    /**
     * The same answer without suspending, for the seam that cannot wait.
     *
     * [tv.nomercy.player.core.controllers.PlayerContext.preferredAudioLanguageFor]
     * resolves into LoadOptions before any backend sees the next item, and it is
     * an ordinary function — so [savedAudioLanguage], which reads storage,
     * cannot answer it. This is what the plugin last read or wrote, held in
     * memory.
     *
     * Null until the plugin has touched the store once. That is the honest
     * answer rather than a guess: an item loaded before the first read starts
     * in the file's own default and the restore corrects it, which is exactly
     * the behaviour this cache exists to avoid REPEATING, not to fake.
     */
    public var cachedAudioLanguage: String? = null
        private set

    /**
     * Adopt a language chosen on another device as this one's choice.
     *
     * A handoff carries the language the viewer was listening to, and the device
     * taking over has to know it before it opens its own transcode session —
     * which is before there is any track list to restore against.
     */
    public suspend fun rememberAudioLanguage(language: String?) {
        if (language.isNullOrBlank()) return
        writeAudio(language)
    }

    // Every read and every write of the audio language goes through these two,
    // so [cachedAudioLanguage] cannot fall behind the store it mirrors.
    private suspend fun readAudio(): String? = store.audio().also { cachedAudioLanguage = it }

    private suspend fun writeAudio(language: String?) {
        cachedAudioLanguage = language
        store.saveAudio(language)
    }

    /** The caption choice the viewer last made, for the same reason. */
    public suspend fun savedSubtitle(): SavedSubtitle? = store.subtitle()

    // Writing is fire-and-forget, and the handle is kept so it can be waited on.
    //
    // A viewer never waits for a preference to be written — the choice has
    // already taken effect in the player and the storage write is bookkeeping.
    // But a test that changes a track and then asks what was remembered is
    // racing that write, and the alternatives are worse: driving the player on
    // the test scheduler hangs, because the player's own metrics and progress
    // intervals never let virtual time reach idle.
    //
    // Each job waits for the one before it, so a restore that read an old value
    // cannot land after a later choice, and awaitWrites() covers every earlier job.
    private fun remember(block: suspend () -> Unit) {
        val before: Job? = lastWrite
        lastWrite =
            launch {
                before?.join()
                block()
            }
    }

    // The event carries a place in the list the player held when it fired.
    private fun <T> trackAt(
        list: List<T>,
        index: Double?,
    ): T? = index?.toInt()?.let(list::getOrNull)

    private var lastWrite: Job? = null

    internal suspend fun awaitWrites() {
        lastWrite?.join()
    }

    // Everything that survives across items. Applied once at install and again
    // on every item, because a new item brings new track lists.
    public open suspend fun restore() {
        if (opts.restoreSubtitle) restoreSubtitle()
        if (opts.restoreAudio) restoreAudio()
        if (opts.restoreQuality) restoreQuality()
    }

    // The list is out, so the want is answered whether or not this item has the
    // language. No list at all cannot answer it.
    //
    // Nothing is owed once it is answered, and a list is announced again every
    // time a viewer switches track — so without the guard the switch is followed
    // by a restore that argues with it, which is chop on the picture and a
    // language that changes back by itself.
    private suspend fun answerSubtitle() {
        if (!subtitlePending) return
        subtitlePending = !restoreSubtitle()
    }

    private suspend fun answerAudio() {
        if (!audioPending) return
        audioPending = !restoreAudio()
    }

    // An attempt that leaves the want standing, for an engine that parses a
    // list without announcing one. Limited to the kinds still owed one, so it
    // cannot walk over a language the viewer has since picked by hand.
    private suspend fun restoreWhatIsOwed() {
        if (opts.restoreSubtitle && subtitlePending) restoreSubtitle()
        if (opts.restoreAudio && audioPending) restoreAudio()
        if (opts.restoreQuality) restoreQuality()
    }

    private suspend fun applyStyle() {
        if (!opts.restoreSubtitleStyle) return
        val style: SubtitleStyle = store.style() ?: return
        player.subtitleStyle(style)
    }

    private suspend fun applyVolume() {
        if (!opts.restoreVolume) return
        store.volume()?.let { level: Int -> player.volume(level, restored) }
        if (store.muted() == true) player.mute(restored)
    }

    // Narrowest match first. A ladder filtered by device capability can drop the
    // exact variant, and a viewer is better served by the same language in a
    // different flavour than by no captions at all.
    private suspend fun restoreSubtitle(): Boolean {
        val startedOn: String? = player.item()?.id
        val available: List<SubtitleTrack> = player.subtitles()
        if (available.isEmpty()) return false
        val current: SubtitleTrack? = player.subtitle()
        val saved: SavedSubtitle? = store.subtitle()

        // The store read suspends. A cursor that moved meanwhile makes `available`
        // the outgoing item's list, and its track would announce as index -1.
        if (player.item()?.id != startedOn) return false

        val wanted: SubtitleTrack? =
            saved
                ?.takeUnless { matches(current, it) }
                ?.let { bestSubtitleFor(available, it) }
                ?.takeUnless { it.id == current?.id }

        if (wanted != null) {
            applySelection { player.subtitle(wanted) }
        }
        // The player drops a track the list no longer holds; the want is then
        // still owed to the item that is loaded now.
        return player.item()?.id == startedOn
    }

    // Three passes, loosening one field at a time: language, kind and format
    // together; then language and kind; then language alone. A viewer who
    // chose forced English gets forced English on an item that carries it and
    // plain English on one that does not, rather than nothing at all.
    private fun bestSubtitleFor(
        available: List<SubtitleTrack>,
        saved: SavedSubtitle,
    ): SubtitleTrack? =
        available.firstOrNull {
            it.language == saved.language &&
                subtitleKindOf(it.label) == saved.kind &&
                it.format == saved.format
        } ?: available.firstOrNull {
            it.language == saved.language && subtitleKindOf(it.label) == saved.kind
        } ?: available
            .firstOrNull { it.language == saved.language }
            ?.let { first -> available[preferFullVariant(available, available.indexOf(first))] }

    // Owed from the cursor move until that kind's list is ANNOUNCED. Per kind,
    // because the two lists do not arrive together, and cleared nowhere else:
    // every other caller restores against a list belonging to another item.
    private var audioPending: Boolean = false
    private var subtitlePending: Boolean = false

    // True only while the plugin itself is selecting a track.
    //
    // The restore goes through the same setter a viewer's tap does, and that
    // setter is what announces a selection — so without this the plugin writes
    // back what it has just read, and a write racing a tap can put the OLD
    // language back on top of the new one.
    private var applying: Boolean = false

    private suspend fun applySelection(select: suspend () -> Unit) {
        applying = true
        try {
            select()
        } finally {
            applying = false
        }
    }

    // Nothing is re-selected once the choice is already in effect: the setter
    // announces, and a tick that re-applies it says so again on the picture.
    //
    // True once a list exists to decide against, whether or not it holds the
    // saved language. False only while there is no list at all.
    private fun matches(
        track: SubtitleTrack?,
        saved: SavedSubtitle,
    ): Boolean =
        track != null &&
            track.language == saved.language &&
            subtitleKindOf(track.label) == saved.kind &&
            track.format == saved.format

    private suspend fun restoreAudio(): Boolean {
        val available: List<AudioTrack> = player.audioTracks()
        if (available.isEmpty()) return false
        val wanted: AudioTrack? =
            readAudio()
                ?.takeUnless { it == player.audioTrack()?.language }
                ?.let { language -> available.firstOrNull { it.language == language } }

        if (wanted != null) {
            applySelection { player.audioTrack(wanted) }
        }
        return true
    }

    // Auto is a stored value, not the absence of one.
    //
    // A viewer who pinned 1080p and then went back to Auto has made a choice
    // both times. Treating the second as "nothing saved" would re-pin 1080p on
    // the next load, which is the same bug as never having saved anything.
    private suspend fun restoreQuality() {
        val saved: SavedQuality = store.quality() ?: return
        if (saved.auto) {
            applySelection { player.quality(null) }
            return
        }
        val level: QualityLevel = player.qualityLevels().firstOrNull { it.height == saved.height } ?: return
        applySelection { player.quality(level) }
    }

    private fun chosenQuality(level: QualityLevel?): SavedQuality =
        if (level == null) SavedQuality(auto = true) else SavedQuality(auto = false, height = level.height)
}

// Marked as ours so a consumer watching every volume change can tell the one it
// caused from the one the plugin replayed at startup.
private val restored: ActionOptions = ActionOptions(source = ActionSource.PLUGIN, silent = true)
