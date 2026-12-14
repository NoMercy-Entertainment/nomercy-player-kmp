// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.conformance

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import tv.nomercy.player.conformance.Scenario
import tv.nomercy.player.conformance.ScenarioAction
import tv.nomercy.player.conformance.firstUnmatched
import tv.nomercy.player.conformance.loadScenarios
import tv.nomercy.player.conformance.scenarioItems
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.events.LevelSwitchedPayload
import tv.nomercy.player.core.media.Chapter
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The video player against the same scenarios the web harness runs.
//
// The shape gate says the methods exist. This says they do the same thing in the
// same order, which is the only claim that makes "a native port of the web
// library" mean anything. A name that exists and emits nothing passes the first
// gate and fails a viewer.
class VideoBehavioralConformanceTest {
    private val file = loadScenarios()

    // Scenarios naming a capability this library does not own yet. Listed by id
    // rather than skipped by a rule, because a "skip what fails" rule grows
    // silently and a list can only be shortened.
    private val notYetOwned =
        setOf(
            // The fake reports duration and canplay while play() is still running,
            // where a real media element reports them after. The scenario asserts
            // the browser's order, so this measures the stand-in rather than the
            // player — core excludes it for the same reason.
            "lifecycle/video-reports-duration-and-canplay",
        )

    private fun relevant(): List<Scenario> =
        file.scenarios
            .filter { it.medium == "video" || it.medium == "both" }
            .filterNot { it.id in notYetOwned }

    private class Capture(
        player: NMVideoPlayer,
    ) {
        private val order: MutableList<String> = mutableListOf()

        init {
            player.context.emitter.onAll { name, _ -> order.add(name) }

            // The firehose is fed by emit() alone and the before-dispatch does
            // not go through it, so without these the entire cancellable seam is
            // invisible — every scenario naming a beforeX fails with the event
            // simply absent. Core's capture says so in a comment and this test
            // was written without it, which is how the comment was earned twice.
            for (name in CoreEvents.all.map { it.name }.filter { it.startsWith("before") }) {
                player.context.emitter.on(EventKey<Any?>(name)) { order.add(name) }
            }
        }

        fun seen(): List<String> = order.toList()
    }

    // The scenario being driven, so a queue action can re-read its playlist.
    private lateinit var current: Scenario

    @Suppress("LongMethod")
    private suspend fun drive(
        player: NMVideoPlayer,
        backend: FakeVideoBackend,
        action: ScenarioAction,
    ) {
        // A cancellation is registered, not called: the scenario says "this next
        // command will be prevented", so the listener has to be in place before
        // the command runs. Ignored, every prevented scenario reports the
        // command succeeding, which is the opposite of what it asserts.
        if (action.preventVia != null) {
            player.context.emitter.on(EventKey<Any?>(action.preventVia!!)) { event ->
                (event as? BeforeEvent<*>)?.preventDefault()
            }
            return
        }

        // What the engine did on its own. A scenario about the film ending is
        // about an event the backend raises, not a method anybody called.
        if (action.backend != null) {
            backend.fire(action.backend!!, backendPayload(action))
            return
        }

        when (action.method) {
            null -> Unit
            "play" -> player.play()
            "pause" -> player.pause()
            "stop" -> player.stop()
            "next" -> player.next()
            "previous" -> player.previous()
            "time" ->
                player.time(
                    action.args
                        .firstOrNull()
                        ?.toString()
                        ?.trim('"')
                        ?.toDouble() ?: 0.0,
                )
            "volume" ->
                player.volume(
                    action.args
                        .firstOrNull()
                        ?.toString()
                        ?.trim('"')
                        ?.toDouble()
                        ?.toInt() ?: 0,
                )
            "mute" -> player.mute()
            "nextChapter" -> player.nextChapter()
            "previousChapter" -> player.previousChapter()
            "playbackRate" ->
                player.playbackRate(
                    action.args
                        .firstOrNull()
                        ?.toString()
                        ?.trim('"')
                        ?.toDouble() ?: 1.0,
                )
            // Re-queued, not ignored. The scenario is about replacing what is
            // loaded, and a driver that treated it as already-done would assert
            // an event nothing emitted.
            "queue" ->
                player.queue(
                    scenarioItems(current).map { VideoItem(id = it.id, url = it.url, title = it.title) },
                )
            // Never silently skipped. A verb nobody implemented that passes by
            // doing nothing is a scenario asserting an event order produced by
            // an empty run.
            else -> error("scenario verb '${action.method}' is not driven here")
        }
    }

    // What the engine hands over with the event.
    //
    // Fired bare, the bridge drops it: forwarding casts the payload to the
    // event's type and a null is not a LevelSwitchedPayload, so the event never
    // reaches anybody and the scenario reads as an unimplemented feature rather
    // than a driver that threw the arguments away.
    private fun backendPayload(action: ScenarioAction): Any? {
        val first = action.args.firstOrNull() as? JsonObject ?: return null

        return when (action.backend) {
            "level-switched" ->
                LevelSwitchedPayload(
                    level = first["level"]?.jsonPrimitive?.content?.toDouble() ?: 0.0,
                )
            else -> null
        }
    }

    private suspend fun run(
        scenario: Scenario,
        host: CoroutineScope,
    ): List<String> {
        current = scenario

        val backend = FakeVideoBackend()

        // On the test's own scheduler, not the player's default one.
        //
        // Without this the player's internal scope is Dispatchers.Default, so
        // anything it LAUNCHES rather than awaits lands on another thread after
        // the assertion has already read the log — and every asynchronous
        // behaviour in the player is invisible to this suite while every
        // scenario still passes. Auto-advance is exactly that shape: `ended`
        // arrives, the advance is launched, and the comparison saw a run that
        // stopped at `ended`.
        val player = NMVideoPlayer(backend, backend, scope = host)
        player.setup()
        player.ready().await()

        val entries = scenarioItems(scenario)
        val items = entries.map { VideoItem(id = it.id, url = it.url, title = it.title) }
        if (items.isNotEmpty()) player.queue(items)

        // The web carries chapters on the playlist item; here they are published.
        // Translating in the driver keeps one fixture driving both ecosystems
        // rather than a scenario per route — and a scenario that named chapters
        // and got none would fail for the driver's reason, not the port's.
        val chapters: List<Chapter> =
            entries
                .firstOrNull()
                ?.chapters
                .orEmpty()
                .map { Chapter(startTime = it.start, title = it.title) }
        if (chapters.isNotEmpty()) player.chapters(chapters)

        // After the queue, exactly as core does it. Subscribing earlier would
        // record the setup traffic every scenario shares and none of them names,
        // and the comparison is a subsequence so it would pass anyway — which is
        // the kind of noise that hides a real ordering change.
        val capture = Capture(player)
        for (action in scenario.actions) {
            drive(player, backend, action)
        }

        // Let anything the last action launched finish before the log is read.
        // A scenario whose final event is produced by a coroutine — an advance
        // after `ended` — would otherwise be compared against a run that had not
        // happened yet.
        yield()

        return capture.seen()
    }

    @Test
    fun everyScenarioProducesTheCanonicalEventOrder() =
        runTest {
            val failures: MutableList<String> = mutableListOf()

            for (scenario in relevant()) {
                val observed = run(scenario, backgroundScope)
                val at = firstUnmatched(scenario.expect, observed)
                if (at != -1) {
                    failures += "${scenario.id}: expected '${scenario.expect[at]}' after " +
                        scenario.expect.take(at).joinToString(", ") + " — observed ${observed.joinToString(", ")}"
                }
            }

            assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        }

    @Test
    fun theComparisonRejectsAReorderedExpectation() {
        // The runner has to be seen failing. A comparison that accepts any order
        // is a green tick over a port that emits everything backwards.
        val one = "one"
        val two = "two"
        val three = "three"

        assertEquals(-1, firstUnmatched(listOf(one, two, three), listOf(one, "extra", two, three)))
        assertTrue(firstUnmatched(listOf(two, one), listOf(one, two)) != -1)
    }

    @Test
    fun thereAreScenariosToRun() {
        // A filter that matched nothing would pass forever.
        assertTrue(relevant().size >= 10, "only ${relevant().size} scenario(s) reached the video player")
    }
}
