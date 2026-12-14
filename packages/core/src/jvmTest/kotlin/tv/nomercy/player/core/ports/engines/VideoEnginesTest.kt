// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports.engines

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// The rules that decide which engine plays, driven against stand-ins.
//
// Stand-ins rather than the real providers, because the answer for libVLC and
// libmpv depends on what is installed on the machine running the test — and the
// thing under test is the DECISION, which must be the same on a machine with
// both engines and a machine with neither.
class VideoEnginesTest {
    private class StubEngine(
        override val id: String,
        private val available: Boolean,
        private val refuses: String? = null,
    ) : VideoEngineProvider {
        override fun isAvailable(): Boolean = available

        override fun whyUnavailable(): String? = if (available) null else "$id is not installed here"

        override fun canDecode(codec: String?): Boolean = refuses == null || codec != refuses

        override fun create(): Nothing = error("no engine is constructed in this test")
    }

    private fun select(
        requested: String?,
        vararg engines: VideoEngineProvider,
    ): EngineSelection = VideoEngines.selectFrom(engines.toList(), requested)

    @Test
    fun anExplicitRequestThatCannotRunIsRefusedRatherThanSwappedOut() {
        // The failure this whole seam exists to prevent. Asking for mpv and
        // silently getting VLC is how a migration reports itself green while
        // never having run once — every fixture passes, on the old engine.
        val decision: EngineSelection = select(MPV, StubEngine(OTHER, true), StubEngine(MPV, false))

        val refusal = decision as? EngineSelection.None
        assertTrue(refusal != null, "an unavailable request was quietly satisfied by another engine")
        assertTrue(refusal.reason.contains(MPV), "the refusal does not name what was asked for: ${refusal.reason}")
    }

    @Test
    fun anExplicitRequestWinsOverPreferenceOrder() {
        val decision: EngineSelection = select(MPV, StubEngine(OTHER, true), StubEngine(MPV, true))

        assertEquals(MPV, (decision as EngineSelection.Chosen).provider.id)
    }

    @Test
    fun withNoRequestTheFirstAvailableEngineIsChosen() {
        // Preference order, not registration order by accident: an engine leads
        // only once it is proven, so the fallback has to be the one that plays.
        val decision: EngineSelection = select(null, StubEngine(OTHER, false), StubEngine(MPV, true))

        assertEquals(MPV, (decision as EngineSelection.Chosen).provider.id)
    }

    @Test
    fun anUnknownIdIsSaidOutLoud() {
        val decision: EngineSelection = select(UNKNOWN, StubEngine(OTHER, true))

        assertTrue((decision as EngineSelection.None).reason.contains(UNKNOWN))
    }

    @Test
    fun aRequestArrivesFromAConfigFileWithWhitespaceOnIt() {
        val decision: EngineSelection = select("  MPV \n", StubEngine(OTHER, true), StubEngine(MPV, true))

        assertEquals(MPV, (decision as EngineSelection.Chosen).provider.id)
    }

    @Test
    fun noEngineAtAllReportsEveryReason() {
        // A desktop with nothing installed has to be able to say why, per
        // engine. "Playback failed" sends a developer looking in the player.
        val decision: EngineSelection = select(null, StubEngine(OTHER, false), StubEngine(MPV, false))

        val reason: String = (decision as EngineSelection.None).reason
        assertTrue(reason.contains(OTHER) && reason.contains(MPV), "not every engine was accounted for: $reason")
    }

    @Test
    fun theRegistryHoldsTheEnginesThisBuildCanConstruct() {
        // One, since libVLC was deleted. The registry is still a list because
        // the next engine will arrive the same way this one did — registered
        // beside the incumbent, proven against the same fixtures, and only then
        // does one of the two go.
        assertEquals(listOf(MPV), VideoEngines.registered.map { provider -> provider.id })
        assertNull(VideoEngines.byId(UNKNOWN))
    }

    // The Hi10P case, as a decision rather than as a device.
    //
    // A phone's AVC decoders stop at High profile, so the leading engine cannot
    // open a High 10 stream at all — and the failure is a black picture with no
    // error, which is why this has to be decided before playback rather than
    // discovered during it.
    @Test
    fun aCodecTheLeadingEngineCannotDecodeGoesToOneThatCan() {
        val hardware = StubEngine(OTHER, available = true, refuses = HIGH_10)
        val software = StubEngine(MPV, available = true)
        val both: List<VideoEngineProvider> = listOf(hardware, software)

        val ordinary = VideoEngines.selectFrom(both.filter { it.canDecode("avc1.640028") }, null)
        assertEquals(OTHER, (ordinary as EngineSelection.Chosen).provider.id)

        val tenBit = VideoEngines.selectFrom(both.filter { it.canDecode(HIGH_10) }, null)
        assertEquals(MPV, (tenBit as EngineSelection.Chosen).provider.id)
    }

    // An explicit request still wins, and is still refused rather than swapped
    // when it cannot run. Somebody who asked for one engine and got another has
    // no way to tell.
    @Test
    fun anExplicitRequestOutranksWhatTheCodecWouldHaveChosen() {
        val decision: EngineSelection = VideoEngines.selectFor(HIGH_10, requested = "nothing-registered")

        assertTrue(decision is EngineSelection.None, "an unregistered request was satisfied by the codec rule")
    }
}

private const val HIGH_10 = "avc1.6E0028"
private const val MPV = "mpv"

// A second engine that is not registered in this build, so the selection rules
// can be driven with two of them however many are really there.
private const val OTHER = "vlc"
private const val UNKNOWN = "gstreamer"
