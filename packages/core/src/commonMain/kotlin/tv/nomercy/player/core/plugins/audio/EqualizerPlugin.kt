// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.audio

import kotlinx.coroutines.Job
import tv.nomercy.player.core.dsp.EqBand
import tv.nomercy.player.core.dsp.EqBands
import tv.nomercy.player.core.dsp.EqPreset
import tv.nomercy.player.core.dsp.EqPresets
import tv.nomercy.player.core.dsp.EqSliderTarget
import tv.nomercy.player.core.dsp.EqSliderValues
import tv.nomercy.player.core.dsp.SliderRange
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugin.PluginOptionField
import tv.nomercy.player.core.plugin.pluginEventKey
import tv.nomercy.player.core.ports.AudioDspGraph

// The ten sliders, and the presets that move them together.
//
// The graph arrives through the constructor rather than through the player, and
// that is not a convenience. The method-surface gate rejected the first version
// of this, which reached the graph through PluginHost: the web player has no
// audioGraph() on its player either — it gets one from a plugin — and adding it
// here would have put a method on the shared contract that only one of the two
// implementations has.
//
// The host constructs this with the graph its engine gave it, which is ordinary
// dependency injection and keeps every engine method out of a plugin's reach.
// A plugin that could call load() behind the player's back is a plugin that can
// desynchronise the state every controller above depends on.
// The web plugin's public surface, method for method. A consumer moving over
// calls these names.
@Suppress("TooManyFunctions")
public open class EqualizerPlugin(
    private val graph: AudioDspGraph?,
    opts: EqualizerOptions,
) : Plugin<EqualizerOptions>() {
    // Spelled out rather than defaulted: a defaulted Kotlin parameter reaches
    // Swift as a required argument, so a default here would break every
    // `EqualizerPlugin(graph)` already written against the framework.
    public constructor(graph: AudioDspGraph?) : this(graph, EqualizerOptions())

    public companion object Manifest : PluginManifest {
        override val id: String = "equalizer"
        override val version: String = "2.0.0"
    }

    override val manifest: PluginManifest get() = Manifest

    // Held rather than fixed: whether a curve is written on every drag is the
    // setting a host tunes while watching what it costs.
    private var opts: EqualizerOptions = opts

    override val options: EqualizerOptions get() = opts

    override fun optionFields(): List<PluginOptionField> =
        listOf(
            PluginOptionField.Toggle(
                key = "autoLoad",
                label = "Read the stored curve on registration",
                value = opts.autoLoad,
                apply = { on -> opts = opts.copy(autoLoad = on) },
            ),
            PluginOptionField.Toggle(
                key = "autoSave",
                label = "Write every band change straight away",
                value = opts.autoSave,
                apply = { on -> opts = opts.copy(autoSave = on) },
            ),
        )

    // The custom preset catalogue and the reading and writing of it, which is a
    // second subject from the sliders and lives in its own file.
    private val store: EqualizerStore = EqualizerStore(opts)

    // The live curve, held here rather than read back from the graph.
    //
    // A graph is a one-way street on most platforms — Media3's processor and
    // AVAudioEngine's nodes take values and do not hand them back — so a UI
    // asking "where is this slider" has to be answered from somewhere. This is
    // that somewhere, and it is written only when the graph is told.
    private var current: List<EqBand> = EqBands.DEFAULT

    private var chosenPreset: String = EqPresets.CUSTOM.name

    private var pre: Double = 1.0

    private var on: Boolean = true

    private val stage: PreGainStage? = graph?.let { PreGainStage.acquire(it) }

    override fun dispose() {
        stage?.let { PreGainStage.release(it) }
    }

    // Whatever the listener left behind, put back before anything reads it.
    //
    // Asynchronous because storage is: one contract covers a synchronous
    // preference file and a remote store, and the plugin cannot know which it
    // was given. The web restores inside its own use() only because a browser's
    // localStorage answers immediately, and its own docblock admits an async
    // backend restores late there too.
    override fun use() {
        if (opts.persistKey == null || !opts.autoLoad) return

        this.launch {
            val restored: EqualizerState? = store.loadPersisted(storage)
            if (restored != null) {
                store.replaceAll(restored.customPresets)

                // An empty band list is a blob written before a curve was ever
                // set. Applying it would flatten a chain the listener has since
                // built rather than leave it where it is.
                if (restored.bands.isNotEmpty()) {
                    current = restored.bands
                    chosenPreset = restored.preset
                    pre = restored.preGain
                    snapAll(current, pre)
                }
            }
        }
    }

    public open fun bands(): List<EqBand> = current

    // One band, which is what a slider drag is. The graph is told about this
    // band only — rebuilding the whole chain on every drag frame drops the
    // filter state and clicks sixty times a second.
    public open fun band(
        frequencyHz: Int,
        gainDb: Double,
    ) {
        val index: Int = current.indexOfFirst { it.frequency == frequencyHz }
        if (index < 0) return

        current = current.toMutableList().also { it[index] = it[index].copy(gainDb = gainDb) }
        // Moving a slider makes the curve the viewer's own, whatever it was
        // called a moment ago. A UI still showing "Rock" after the viewer has
        // edited it is claiming something untrue about what they are hearing.
        chosenPreset = EqPresets.CUSTOM.name
        rampBand(frequencyHz, gainDb)
        persist()
        emit(EqualizerEventKeys.BandChanged, EqualizerEvents.BandChanged(current[index]))
    }

    public open fun preGain(): Double = pre

    public open fun preGain(sliderValue: Double) {
        pre = EqBands.preGainLinear(sliderValue)
        rampPreGain(pre)
        persist()
    }

    // Built-ins first, then whatever the consumer added, in the order they added
    // it. A menu that reordered itself as presets were saved would move the
    // entry under a viewer's thumb between one press and the next.
    public open fun presets(): List<EqPreset> = EqPresets.BUILTIN + store.customPresets()

    // A curve the listener built, kept under a name and stored with the rest.
    //
    // Replaces silently on a name collision, matching the web: saving over
    // "Late night" is what a viewer means by saving it again, and refusing
    // would leave them with no way to correct one.
    public open fun addCustomPreset(preset: EqPreset) {
        store.add(preset)
        persist()
    }

    // Built-ins are not removable. A catalogue a viewer can empty is one they
    // can lock themselves out of, and the built-ins are the floor everything
    // else is compared against.
    public open fun removePreset(name: String) {
        if (store.remove(name)) persist()
    }

    public open fun preset(): String = chosenPreset

    // The whole curve at once, because choosing a preset is one decision. Sent
    // band by band, a listener hears the chain reshape as a swoop.
    public open fun preset(name: String) {
        // Built-in by name first, then the custom catalogue — the web's
        // resolution order, and the one that stops a saved preset shadowing a
        // built-in a viewer expects to be able to get back to.
        val preset: EqPreset =
            EqPresets.byName(name)
                ?: store.customPresets().firstOrNull { it.name == name }
                ?: return

        current = preset.bands
        chosenPreset = preset.name
        snapAll(current, pre)
        persist()
        emit(EqualizerEventKeys.PresetChanged, EqualizerEvents.PresetChanged(preset.name))
    }

    public open fun reset() {
        current = EqBands.DEFAULT
        chosenPreset = EqPresets.CUSTOM.name
        pre = 1.0
        snapAll(current, pre)
        persist()
    }

    public open fun enabled(equalizer: Boolean) {
        on = equalizer
        graph?.eqEnabled(equalizer)
    }

    // Distinct from Plugin.enabled(), which is whether the plugin is running at
    // all. A viewer can switch the equaliser off while the plugin stays
    // registered, and those are different states — one keeps the curve, the
    // other forgets there was one.
    public open fun equalizerEnabled(): Boolean = on

    // Whether there is anywhere for these numbers to go.
    //
    // A UI should draw the controls disabled rather than let a viewer move
    // sliders that change nothing. Silently accepting the calls is how a
    // control comes to look broken instead of absent.
    public open fun available(): Boolean = graph != null

    // The resonance width of one band.
    //
    // Spelled `bandwidth` on EqBand and `q` on the reference, which are the
    // same number: a biquad's Q. Named for the reference here because this is
    // the consumer-facing accessor and a UI porting from the web should not
    // have to discover that the field was renamed on the way across.
    //
    // An absent band answers 1, the reference's own default, rather than
    // throwing — a UI drawing a control for a frequency this curve does not
    // carry gets a neutral value instead of a crash.
    public open fun q(frequencyHz: Int): Double = current.firstOrNull { it.frequency == frequencyHz }?.bandwidth ?: 1.0

    // Clamped upward, because a Q of zero is a filter with no width and the
    // reference clamps at the same hundredth of a thousandth for the same
    // reason.
    public open fun q(
        frequencyHz: Int,
        value: Double,
    ) {
        val index: Int = current.indexOfFirst { it.frequency == frequencyHz }
        if (index < 0) return

        val safe: Double = maxOf(MIN_Q, value)
        current = current.toMutableList().also { it[index] = it[index].copy(bandwidth = safe) }
        graph?.setEqBands(current)
        persist()
    }

    // The ranges a slider should be built from, so a UI does not hardcode them
    // and then disagree with the curve it is driving.
    public open fun sliderValues(): EqSliderValues = opts.sliderValues

    public open fun bandSliderMin(frequencyHz: Int): Double = rangeFor(frequencyHz).min

    public open fun bandSliderMax(frequencyHz: Int): Double = rangeFor(frequencyHz).max

    public open fun bandSliderStep(frequencyHz: Int): Double = rangeFor(frequencyHz).step

    // The band's gain as a 0..100 position, which is what a slider wants.
    //
    // Centre is 50 for a band, because a band runs symmetrically about zero.
    // Pre-gain does not: its offset is half its travel, which is the
    // reference's own arithmetic and the reason this is not simply
    // (gain - min) / (max - min).
    public open fun bandSliderValue(frequencyHz: Int): Double {
        val band: EqBand = current.firstOrNull { it.frequency == frequencyHz } ?: return 0.0
        val range: SliderRange = rangeFor(frequencyHz)
        val offset: Double = if (frequencyHz == PRE_GAIN_FREQUENCY) range.max / 2 else range.max

        return ((band.gainDb + offset) / range.totalSteps) * PERCENT
    }

    private fun rangeFor(frequencyHz: Int): SliderRange =
        opts.sliderValues.sliderRangeFor(
            if (frequencyHz == PRE_GAIN_FREQUENCY) EqSliderTarget.PRE_GAIN else EqSliderTarget.BAND,
        )

    // Writing the curve out when the host asked not to do it automatically.
    //
    // Separate from persist() because that one is the autoSave path and does
    // nothing when autoSave is off — which left a host that turned autoSave off
    // with no way to save at all, so its viewers' settings were simply lost.
    public open suspend fun save() {
        store.save(storage, snapshot())
    }

    // The other half of the same pair. Reading the curve back is what setup
    // does on registration, and a host that reloads a profile mid-session had
    // no way to ask for it.
    public open suspend fun restore() {
        val restored: EqualizerState = store.loadPersisted(storage) ?: return
        if (restored.bands.isEmpty()) return

        current = restored.bands
        chosenPreset = restored.preset
        pre = restored.preGain
        store.replaceAll(restored.customPresets)
        snapAll(current, pre)
    }

    private fun snapshot(): EqualizerState =
        EqualizerState(
            bands = current,
            preset = chosenPreset,
            preGain = pre,
            customPresets = store.customPresets(),
        )

    // Nothing at all when no key was configured, which is also what keeps this
    // safe to call from a plugin nobody registered: reaching the scoped storage
    // needs a host, and a consumer who asked for no persistence should not need
    // one to move a slider.
    private fun persist() {
        if (opts.persistKey == null) return

        this.launch {
            store.autoSave(
                storage,
                EqualizerState(
                    bands = current,
                    preset = chosenPreset,
                    preGain = pre,
                    customPresets = store.customPresets(),
                ),
            )
        }
    }

    // A drag ramps; a preset, a reset or a restore is a deliberate switch and
    // snaps, the same distinction the web's own applyAllToNodes() (direct
    // `.value =`) draws against rampParam(). Cancels whatever was mid-ramp so a
    // stale tick does not fight the value this just set.
    private fun snapAll(
        bands: List<EqBand>,
        preGainLinear: Double,
    ) {
        preGainRampJob?.cancel()
        appliedPreGain = preGainLinear
        stage?.setEqualizer(preGainLinear)

        bandRampJobs.values.forEach { it.cancel() }
        bandRampJobs.clear()
        for (band in bands) appliedBandGains[band.frequency] = band.gainDb
        graph?.setEqBands(bands)
    }

    private fun rampPreGain(target: Double) {
        preGainRampJob?.cancel()

        val tau: Double? = opts.smoothingTimeConstantSeconds
        if (tau == null || tau <= 0.0) {
            appliedPreGain = target
            stage?.setEqualizer(target)
            return
        }

        val alpha: Double = rampAlpha(tau)
        // The lifecycle's interval waits a period before its first call, and
        // the loop this replaced stepped before its first delay — so the
        // opening move happens here, or the ramp would stall for a tick.
        stepPreGain(target, alpha)
        if (kotlin.math.abs(target - appliedPreGain) > RAMP_EPSILON) {
            preGainRampJob = this.interval(RAMP_TICK_MS.toLong()) { stepPreGain(target, alpha) }
        }
    }

    // One tick of the exponential approach, or the snap that ends it. Cancels
    // the ramp from inside rather than leaving an interval running against a
    // value that has already arrived.
    private fun stepPreGain(
        target: Double,
        alpha: Double,
    ) {
        if (kotlin.math.abs(target - appliedPreGain) > RAMP_EPSILON) {
            appliedPreGain += (target - appliedPreGain) * alpha
            stage?.setEqualizer(appliedPreGain)
        } else {
            appliedPreGain = target
            stage?.setEqualizer(target)
            preGainRampJob?.cancel()
        }
    }

    // The web's own curve, reproduced over [AudioDspGraph.bandGain] the same
    // way MixerPlugin reproduces it over preGain — see that file for why a
    // ticked coroutine and not a platform ramp primitive.
    private fun rampBand(
        frequencyHz: Int,
        targetGainDb: Double,
    ) {
        bandRampJobs[frequencyHz]?.cancel()

        val tau: Double? = opts.smoothingTimeConstantSeconds
        val start: Double = appliedBandGains[frequencyHz] ?: targetGainDb
        if (tau == null || tau <= 0.0) {
            appliedBandGains[frequencyHz] = targetGainDb
            graph?.bandGain(frequencyHz, targetGainDb)
            return
        }

        val alpha: Double = rampAlpha(tau)
        appliedBandGains[frequencyHz] = start
        // Opening move now, for the same reason rampPreGain takes one.
        stepBandGain(frequencyHz, targetGainDb, alpha)
        if (kotlin.math.abs(targetGainDb - (appliedBandGains[frequencyHz] ?: targetGainDb)) > RAMP_EPSILON) {
            bandRampJobs[frequencyHz] =
                this.interval(RAMP_TICK_MS.toLong()) {
                    stepBandGain(frequencyHz, targetGainDb, alpha)
                }
        }
    }

    // The per-band twin of [stepPreGain].
    private fun stepBandGain(
        frequencyHz: Int,
        targetGainDb: Double,
        alpha: Double,
    ) {
        val value: Double = appliedBandGains[frequencyHz] ?: targetGainDb
        if (kotlin.math.abs(targetGainDb - value) > RAMP_EPSILON) {
            val next: Double = value + (targetGainDb - value) * alpha
            appliedBandGains[frequencyHz] = next
            graph?.bandGain(frequencyHz, next)
        } else {
            appliedBandGains[frequencyHz] = targetGainDb
            graph?.bandGain(frequencyHz, targetGainDb)
            bandRampJobs[frequencyHz]?.cancel()
        }
    }

    private fun rampAlpha(tau: Double): Double {
        val stepSeconds: Double = RAMP_TICK_MS / MILLIS_PER_SECOND
        return 1.0 - kotlin.math.exp(-stepSeconds / tau)
    }

    private var appliedPreGain: Double = 1.0
    private var preGainRampJob: Job? = null
    private val appliedBandGains: MutableMap<Int, Double> = mutableMapOf()
    private val bandRampJobs: MutableMap<Int, Job> = mutableMapOf()
}

// A 60 Hz ramp, matching the rate a browser's own audio param automation is
// perceived at — the same tick MixerPlugin's ramp uses.
private const val RAMP_TICK_MS: Double = 1000.0 / 60.0

private const val MILLIS_PER_SECOND: Double = 1000.0

// Below this the difference is inaudible and the ramp is just spending ticks
// approaching a value it will never exactly reach.
private const val RAMP_EPSILON: Double = 0.0005

// What the plugin publishes, and what a consumer subscribes to on the player.
//
// Both halves, because a plugin's emit is namespaced on the way out and a
// listener built from the wrong one never fires -- the same pairing
// AudioGraphEvents declares next door.
//
// The sealed EqualizerEvents payloads have been declared since the port began
// with ZERO references anywhere in the library -- no key, no emit, no listener.
// A payload type nothing sends is a contract nobody can hold. These are the
// keys it was missing.
//
// The events existed in the reference and not here. The web's EqualizerPanel is
// built on `band:changed` and `preset:changed`; without them a native panel can
// only see the changes it made itself, so a preset applied from a remote, a
// restored session or another view leaves every slider showing the old curve.
public object EqualizerEventKeys {
    /** A band's gain moved. Carries the band as it now stands. */
    public val BandChanged: EventKey<EqualizerEvents.BandChanged> = EventKey("band:changed")

    /** A preset was applied. Null name after a reset, as the payload declares. */
    public val PresetChanged: EventKey<EqualizerEvents.PresetChanged> = EventKey("preset:changed")

    public val BandChangedOnPlayer: EventKey<EqualizerEvents.BandChanged> =
        pluginEventKey(EqualizerPlugin.Manifest, "band:changed")

    public val PresetChangedOnPlayer: EventKey<EqualizerEvents.PresetChanged> =
        pluginEventKey(EqualizerPlugin.Manifest, "preset:changed")
}

// The reference's clamp, to the hundredth of a thousandth: a Q of zero is a
// filter with no width at all.
private const val MIN_Q: Double = 0.0001

// Pre-gain rides in the band table under a frequency no audio band uses, which
// is how the reference addresses it through the same slider API.
private const val PRE_GAIN_FREQUENCY: Int = 0

private const val PERCENT: Double = 100.0
