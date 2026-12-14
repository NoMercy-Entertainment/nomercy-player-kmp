// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugin

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.SeekPosition
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.fakes.RecordingTransportCommands
import tv.nomercy.player.core.plugins.session.MediaSessionEventKeys
import tv.nomercy.player.core.plugins.session.MediaSessionMetadata
import tv.nomercy.player.core.ports.TransportPlaybackState
import tv.nomercy.player.core.ports.fakes.FakeSystemTransport
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class DemoItem(
    override val id: String = "1",
    override val url: String = "https://media.example.test/blade-runner-2049.mkv",
    override val title: String? = "Blade Runner 2049",
) : PlaylistItem

// Both halves of the conversation, over the player's real event bus.
//
// The bus is real because the mapping is the whole plugin: which event becomes
// which state, and which of them takes the item off the lock screen. A fake bus
// would let this pass while the events it subscribes to were renamed underneath
// it.
@Suppress("LargeClass")
class MediaSessionPluginTest {
    private class Wiring(
        val player: ComposedPlayer,
        val plugin: MediaSessionPlugin,
        val transport: FakeSystemTransport,
        val commands: RecordingTransportCommands,
    )

    private suspend fun wire(): Wiring {
        val transport = FakeSystemTransport()
        val commands = RecordingTransportCommands()
        val plugin = MediaSessionPlugin(commands = commands, openTransport = { transport })
        val player = ComposedPlayer(backend = null)

        player.setup(PlayerConfig())
        player.addPlugin(plugin)
        return Wiring(player, plugin, transport, commands)
    }

    @Test
    fun theItemThatStartsPlayingReachesTheLockScreen() =
        runTest {
            val wiring: Wiring = wire()

            wiring.player.emit(CoreEvents.Item, ItemChange(item = DemoItem(), index = 0))

            assertEquals("Blade Runner 2049", wiring.transport.lastNowPlaying?.title)
        }

    @Test
    fun theItemsEitherSideOfThePlayingOneReachTheTransport() =
        runTest {
            // A car lists what it is given, and a driver moves by picking the row
            // above or below. One published item is a list with nothing to pick.
            val wiring: Wiring = wireWithQueue(queued("1", "First"), queued("2", "Second"), queued("3", "Third"))

            wiring.player.item("2", autoplay = false)

            assertEquals("Second", wiring.transport.lastNowPlaying?.title)
            assertEquals(
                "First",
                wiring.transport.lastNeighbours
                    ?.first
                    ?.title,
                "the row before is missing",
            )
            assertEquals(
                "Third",
                wiring.transport.lastNeighbours
                    ?.second
                    ?.title,
                "the row after is missing",
            )
        }

    @Test
    fun theFirstItemHasNothingBeforeItAndTheLastNothingAfter() =
        runTest {
            // Left out, never an empty row: a head unit prints "Not Provided" for one.
            val wiring: Wiring = wireWithQueue(queued("1", "First"), queued("2", "Second"))

            wiring.player.item("1", autoplay = false)
            val atTheStart = wiring.transport.lastNeighbours
            wiring.player.item("2", autoplay = false)
            val atTheEnd = wiring.transport.lastNeighbours

            assertEquals(null to "Second", atTheStart?.first?.title to atTheStart?.second?.title)
            assertEquals("First" to null, atTheEnd?.first?.title to atTheEnd?.second?.title)
        }

    @Test
    fun aTrackAddedToTheQueueBecomesTheNextRowWithoutAnItemChange() =
        runTest {
            val wiring: Wiring = wireWithQueue(queued("1", "First"))
            wiring.player.item("1", autoplay = false)
            assertEquals(null, wiring.transport.lastNeighbours?.second, "a one-item queue claimed a next row")

            wiring.player.queueAppend(listOf(queued("2", "Second")))

            assertEquals(
                "Second",
                wiring.transport.lastNeighbours
                    ?.second
                    ?.title,
                "the car still lists the old queue",
            )
        }

    @Test
    fun aMirroringDeviceClaimsNoRowsFromItsOwnQueue() =
        runTest {
            // Its queue is not the one the session elsewhere moves through.
            val transport = FakeSystemTransport()
            val plugin =
                object : MediaSessionPlugin(RecordingTransportCommands(), { transport }) {
                    override fun isPassivelyMirroring(): Boolean = true
                }
            val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)
            player.setup(PlayerConfig())
            player.addPlugin(plugin)
            player.queue(listOf(queued("1", "First"), queued("2", "Second"), queued("3", "Third")))

            player.item("2", autoplay = false)

            assertEquals(null to null, transport.lastNeighbours)
        }

    // With a backend, unlike wire(): moving through a queue loads each item.
    private suspend fun kotlinx.coroutines.test.TestScope.wireWithQueue(vararg items: PlaylistItem): Wiring {
        val transport = FakeSystemTransport()
        val commands = RecordingTransportCommands()
        val plugin = MediaSessionPlugin(commands = commands, openTransport = { transport })
        val player = ComposedPlayer(backend = FakeMediaBackend(), scope = backgroundScope)

        player.setup(PlayerConfig())
        player.addPlugin(plugin)
        player.queue(items.toList())
        return Wiring(player, plugin, transport, commands)
    }

    private fun queued(
        id: String,
        title: String,
    ): PlaylistItem = DemoItem(id = id, url = "https://media.example.test/$id.flac", title = title)

    @Test
    fun anItemWithNoTitleFallsBackToItsFileName() =
        runTest {
            // A local file added by hand. Showing the whole URL on a lock screen is
            // worse than showing the part of it a person recognises.
            val wiring: Wiring = wire()

            wiring.player.emit(
                CoreEvents.Item,
                ItemChange(item = DemoItem(title = null), index = 0),
            )

            assertEquals("blade-runner-2049.mkv", wiring.transport.lastNowPlaying?.title)
        }

    @Test
    fun playAndPauseReachTheSystemAsStates() =
        runTest {
            val wiring: Wiring = wire()

            wiring.player.emit(CoreEvents.Play, PlaySource())
            assertEquals(TransportPlaybackState.PLAYING, wiring.transport.lastState)

            wiring.player.emit(CoreEvents.Pause, PlaySource())
            assertEquals(TransportPlaybackState.PAUSED, wiring.transport.lastState)
        }

    @Test
    fun aWaitForDataStopsTheSystemClockAndPlayingStartsItAgain() =
        runTest {
            val wiring: Wiring = wire()
            wiring.player.emit(CoreEvents.Play, PlaySource())
            assertEquals(1.0, wiring.transport.lastPlaybackRate)

            wiring.player.emit(CoreEvents.BackendWaiting, Unit)
            assertEquals(TransportPlaybackState.PLAYING, wiring.transport.lastState)
            assertEquals(0.0, wiring.transport.lastPlaybackRate, "a stall must not keep counting")

            wiring.player.emit(CoreEvents.Playing, Unit)
            assertEquals(1.0, wiring.transport.lastPlaybackRate)
        }

    @Test
    fun aPauseDuringAWaitEndsTheWait() =
        runTest {
            val wiring: Wiring = wire()
            wiring.player.emit(CoreEvents.Play, PlaySource())
            wiring.player.emit(CoreEvents.BackendWaiting, Unit)

            wiring.player.emit(CoreEvents.Pause, PlaySource())
            wiring.player.emit(CoreEvents.Play, PlaySource())

            assertEquals(1.0, wiring.transport.lastPlaybackRate)
        }

    @Test
    fun stoppingTakesTheItemOffTheLockScreenAndEndingDoesNot() =
        runTest {
            // The difference that matters on a queue. Ended is one track finishing
            // with another about to start; clearing there makes the notification
            // blink out between every one of them. Stop is a viewer closing the
            // player, and leaving the item up after that is a lock screen still
            // offering to control something that is gone.
            val ending: Wiring = wire()
            ending.player.emit(CoreEvents.Ended, Unit)
            assertEquals(TransportPlaybackState.STOPPED, ending.transport.lastState)
            assertFalse(ending.transport.cleared, "the end of a track blanked the lock screen")

            val stopping: Wiring = wire()
            stopping.player.emit(CoreEvents.Stop, PlaySource())
            assertTrue(stopping.transport.cleared, "stopping left the item on the lock screen")
        }

    @Test
    fun aTimeTickDoesNotTalkToTheOperatingSystem() =
        runTest {
            // Every one of these systems is given a position and a rate and works
            // the rest out itself. A push per tick is several a second of
            // cross-process traffic telling a lock screen what it already knew.
            val wiring: Wiring = wire()
            wiring.player.emit(CoreEvents.Play, PlaySource())
            val before: Int = wiring.transport.pushes.size

            repeat(10) { tick ->
                wiring.player.emit(
                    CoreEvents.Time,
                    TimeUpdate(time = tick.toDouble(), duration = 100.0, percentage = tick.toDouble()),
                )
            }

            assertEquals(before, wiring.transport.pushes.size, "a time tick reached the operating system")
        }

    @Test
    fun aTransportReleasedFromOutsideIsReopenedOnTheNextPush() =
        runTest {
            // The real scenario: another engine's own transport construction
            // released this plugin's transport out from under it (Android's
            // single-owner Media3SystemTransport contract — see
            // SystemTransport.isReleased's own doc). Confirmed live: leaving a
            // video screen while a passive music mirror kept running left the
            // notification permanently gone, because nothing noticed the held
            // transport had gone stale minutes earlier.
            val opened: MutableList<FakeSystemTransport> = mutableListOf()
            val commands = RecordingTransportCommands()
            val plugin =
                MediaSessionPlugin(
                    commands = commands,
                    openTransport = { FakeSystemTransport().also { opened += it } },
                )
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())
            player.addPlugin(plugin)

            player.emit(CoreEvents.Item, ItemChange(item = DemoItem(), index = 0))
            assertEquals(1, opened.size, "the plugin did not open its first transport on install")
            val first: FakeSystemTransport = opened[0]
            assertEquals("Blade Runner 2049", first.lastNowPlaying?.title)

            // Simulate the takeover: something else released this exact
            // instance, exactly what Media3SystemTransport.release() does when
            // called from outside (its own pre-emptive release in a newer
            // instance's constructor, or an explicit dispose elsewhere).
            first.release()

            player.emit(CoreEvents.Play, PlaySource())

            assertEquals(2, opened.size, "a push after the takeover did not reopen a transport")
            val second: FakeSystemTransport = opened[1]
            assertTrue(second.pushes.contains("actions"), "the reopened transport was never wired with action handlers")
            assertEquals(
                TransportPlaybackState.PLAYING,
                second.lastState,
                "the reopened transport did not receive the push",
            )
            assertEquals(null, first.lastState, "the stale transport was pushed into instead of the reopened one")
        }

    @Test
    fun aReopenedTransportGetsTheCurrentItemAndStateNotOnlyTheNextPush() =
        runTest {
            val opened: MutableList<FakeSystemTransport> = mutableListOf()
            val plugin =
                MediaSessionPlugin(
                    commands = RecordingTransportCommands(),
                    openTransport = { FakeSystemTransport().also { opened += it } },
                )
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())
            player.addPlugin(plugin)
            player.emit(CoreEvents.Item, ItemChange(item = DemoItem(), index = 0))
            player.emit(CoreEvents.Play, PlaySource())

            opened[0].release()
            player.emit(CoreEvents.Pause, PlaySource())

            val second: FakeSystemTransport = opened[1]
            assertEquals("Blade Runner 2049", second.lastNowPlaying?.title, "the reopened session shows no item")
            assertEquals(TransportPlaybackState.PAUSED, second.lastState)
        }

    @Test
    fun republishClaimsTheSessionBackWithoutAnyPlayerEvent() =
        runTest {
            // After a cast hand-back the cast mirror's transport is released and the
            // local player is already playing: no Play event follows, so nothing pushes.
            val opened: MutableList<FakeSystemTransport> = mutableListOf()
            val plugin =
                MediaSessionPlugin(
                    commands = RecordingTransportCommands(),
                    openTransport = { FakeSystemTransport().also { opened += it } },
                )
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())
            player.addPlugin(plugin)
            player.emit(CoreEvents.Item, ItemChange(item = DemoItem(), index = 0))
            player.emit(CoreEvents.Play, PlaySource())

            opened[0].release()
            plugin.republish()

            assertEquals(2, opened.size, "republish did not reopen the superseded transport")
            assertEquals("Blade Runner 2049", opened[1].lastNowPlaying?.title)
            assertEquals(TransportPlaybackState.PLAYING, opened[1].lastState)
        }

    @Test
    fun stopClearsTheReopenedTransportAfterTakeover() =
        runTest {
            val opened = mutableListOf<FakeSystemTransport>()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())
            player.addPlugin(
                MediaSessionPlugin(RecordingTransportCommands()) {
                    FakeSystemTransport().also { opened += it }
                },
            )

            opened.single().release()
            player.emit(CoreEvents.Play, PlaySource())
            val reopened = opened[1]
            player.emit(CoreEvents.Stop, PlaySource())

            assertEquals(TransportPlaybackState.STOPPED, reopened.lastState)
            assertTrue(reopened.cleared, "stop left the reopened transport visible")
        }

    @Test
    fun aSeekDoesTalkToTheOperatingSystemBecauseItCannotBeInferred() =
        runTest {
            // The one thing a system extrapolating from position and rate cannot
            // work out. Without this the lock screen's scrubber walks on from where
            // the viewer left rather than from where they landed.
            val wiring: Wiring = wire()
            wiring.player.emit(CoreEvents.Play, PlaySource())

            wiring.player.emit(CoreEvents.Seek, SeekPosition(time = 30.0))

            assertEquals(30_000, wiring.transport.lastPositionMs)
            assertEquals(TransportPlaybackState.PLAYING, wiring.transport.lastState, "the seek changed the state")
        }

    @Test
    fun thePositionPushedIsWhereverTheTicksHadReached() =
        runTest {
            // The ticks are not silent, they are unpushed. A pause after two minutes
            // has to say two minutes, which means the ticks were being remembered.
            val wiring: Wiring = wire()

            wiring.player.emit(
                CoreEvents.Time,
                TimeUpdate(time = 120.0, duration = 6_000.0, percentage = 2.0),
            )
            wiring.player.emit(CoreEvents.Pause, PlaySource())

            assertEquals(120_000, wiring.transport.lastPositionMs)
        }

    @Test
    fun aNewItemStartsFromTheBeginningRatherThanTheLastOnesPosition() =
        runTest {
            // Otherwise the second track's lock screen opens ninety minutes in,
            // because that is where the first one ended.
            val wiring: Wiring = wire()
            wiring.player.emit(
                CoreEvents.Time,
                TimeUpdate(time = 5_400.0, duration = 5_400.0, percentage = 100.0),
            )

            wiring.player.emit(CoreEvents.Item, ItemChange(item = DemoItem(id = "2"), index = 1))
            wiring.player.emit(CoreEvents.Play, PlaySource())

            assertEquals(0, wiring.transport.lastPositionMs)
        }

    @Test
    fun anExhaustedQueueClearsRatherThanKeepingTheLastItemUp() =
        runTest {
            // ffd3e62 deliberately rerouted announce(null) to clearNowPlaying()
            // rather than the heavier clear() — the latter also unpublishes the
            // session, which turned every ordinary track change's transient null
            // (see announce()'s own comment) into a spurious stop/republish cycle
            // and reintroduced ForegroundServiceDidNotStartInTimeException on a
            // real device. clearNowPlaying() still blanks the displayed metadata,
            // which is all a genuinely exhausted queue needs.
            val wiring: Wiring = wire()
            wiring.player.emit(CoreEvents.Item, ItemChange(item = DemoItem(), index = 0))

            wiring.player.emit(CoreEvents.Item, ItemChange(item = null, index = 1))

            assertTrue(wiring.transport.nowPlayingCleared, "the last item stayed on the lock screen")
            assertFalse(wiring.transport.cleared, "exhaustion should not unpublish the session")
        }

    @Test
    fun everyButtonTheSystemOffersReachesThePlayer() =
        runTest {
            val wiring: Wiring = wire()

            wiring.transport.simulateOsAction("play")
            wiring.transport.simulateOsAction("pause")
            wiring.transport.simulateOsAction("next")
            wiring.transport.simulateOsAction("previous")
            wiring.transport.simulateOsAction("stop")
            wiring.transport.simulateOsSeek(30_000)

            assertEquals(
                listOf("play", "pause", "next", "previous", "stop", "seekTo:30000"),
                wiring.commands.calls,
            )
        }

    @Test
    fun theSkipButtonsReachThePlayerAsAnIntervalRatherThanAPosition() =
        runTest {
            // A different button from the scrubber and a different question: how far
            // from here, not where to. Both platforms hide theirs when no handler is
            // registered, so a transport with nothing wired here is a lock screen
            // with the two jump controls missing rather than one that ignores them.
            val wiring: Wiring = wire()

            wiring.transport.simulateOsSkipForward(15_000)
            wiring.transport.simulateOsSkipBackward(5_000)

            assertEquals(listOf("skipForward:15000", "skipBackward:5000"), wiring.commands.calls)
            assertTrue(
                wiring.transport.offeredActions().containsAll(setOf("skipForward", "skipBackward")),
                "the system was offered no skip buttons to draw",
            )
        }

    @Test
    fun aPluginInstalledAfterPlaybackStartedStillFillsTheLockScreen() =
        runTest {
            // The common order, not an edge case: a consumer builds the player,
            // queues, plays, and installs the session plugin a line further down.
            // The item event has already been and gone by then, so a plugin that
            // only ever listens shows nothing until the track changes.
            val transport = FakeSystemTransport()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())
            player.queue(listOf(DemoItem()))

            player.addPlugin(MediaSessionPlugin(RecordingTransportCommands(), openTransport = { transport }))

            assertEquals("Blade Runner 2049", transport.lastNowPlaying?.title)
        }

    @Test
    fun aPluginInstalledWithNothingPlayingLeavesTheLockScreenAlone() =
        runTest {
            // The other half of the seed. An empty queue is not an item to announce,
            // and announcing one would put a blank notification up for a player that
            // has not been asked to play anything yet.
            val transport = FakeSystemTransport()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())

            player.addPlugin(MediaSessionPlugin(RecordingTransportCommands(), openTransport = { transport }))

            assertEquals(null, transport.lastNowPlaying)
        }

    @Test
    fun publishingARemoteVolumePushesTheExactPercentToTheTransport() =
        runTest {
            // A consumer subclass calls this every time the ACTIVE device's real,
            // server-reported level changes — see publishRemoteVolume's own doc.
            // Exposed here through a tiny subclass the same way AppMusicMediaSessionPlugin
            // exposes onMirrorChanged over publishMirroredItem/publishMirroredState.
            val transport = FakeSystemTransport()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())

            val plugin =
                object : MediaSessionPlugin(RecordingTransportCommands(), openTransport = { transport }) {
                    fun publish(percent: Int) = publishRemoteVolume(percent)
                }
            player.addPlugin(plugin)

            plugin.publish(64)

            assertEquals(64, transport.lastDeviceVolumePercent)
        }

    @Test
    fun aDraggedSystemVolumeReachesWhicheverHandlerASubclassWired() =
        runTest {
            // handlers() wires onVolumeSet = volumeSetHandler() unconditionally —
            // this proves the wire is live end to end rather than merely present
            // on TransportActions.
            val transport = FakeSystemTransport()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())
            var received = -1

            val plugin =
                object : MediaSessionPlugin(RecordingTransportCommands(), openTransport = { transport }) {
                    override fun volumeSetHandler(): (Int) -> Unit = { percent -> received = percent }
                }
            player.addPlugin(plugin)

            transport.simulateOsVolumeSet(88)

            assertEquals(88, received)
        }

    @Test
    fun whilePassivelyMirroringTheLocalEnginesOwnPlayAndPauseNeverReachTheTransport() =
        runTest {
            // The real bug: a device mirroring another one's session pauses its OWN
            // idle engine every frame to guarantee it never becomes a second stream
            // (MusicConnectPlugin.applyPassiveFrame). That local pause fires the
            // same CoreEvents.Pause a genuine local press does, and unguarded it
            // raced publishMirroredState — the consumer's real source of truth
            // while mirroring — for the transport's PlaybackState. Confirmed live,
            // real Samsung device, 2026-09-09: a passively mirrored, genuinely
            // PLAYING session visibly flickered paused/playing on the system
            // notification, in lockstep with the far side's ~5s position-report
            // cadence.
            val transport = FakeSystemTransport()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())

            val plugin =
                object : MediaSessionPlugin(RecordingTransportCommands(), openTransport = { transport }) {
                    override fun isPassivelyMirroring(): Boolean = true

                    fun publishMirror(
                        item: PlaylistItem,
                        isPlaying: Boolean,
                        positionMs: Long,
                        durationMs: Long,
                    ) {
                        publishMirroredItem(item, durationMs)
                        publishMirroredState(isPlaying, positionMs)
                    }
                }
            player.addPlugin(plugin)

            // What the consumer actually wants shown: the far side is playing.
            plugin.publishMirror(DemoItem(), isPlaying = true, positionMs = 5_000, durationMs = 240_000)
            assertEquals(TransportPlaybackState.PLAYING, transport.lastState)

            // The local, idle engine being kept quiet on purpose — must not
            // overwrite what publishMirror just said.
            player.emit(CoreEvents.Pause, PlaySource())
            assertEquals(
                TransportPlaybackState.PLAYING,
                transport.lastState,
                "the locally-idle engine's own Pause overwrote the mirrored PLAYING state",
            )

            player.emit(CoreEvents.Play, PlaySource())
            assertEquals(
                TransportPlaybackState.PLAYING,
                transport.lastState,
                "the local engine's own Play reached the transport while mirroring",
            )
        }

    @Test
    fun publishMirroredItemCarriesTheFarSidesRealDurationNotTheLocalEnginesUnknown() =
        runTest {
            // The other half of the same live bug: a mirroring device's own engine
            // never loads anything, so CoreEvents.Time never fires and the base
            // nowPlayingFor()'s durationMs field stays 0 forever. Before this fix,
            // publishMirroredItem published that 0 regardless of what the far side
            // (the frame this call is built from) actually reported — Media3 draws
            // no seek bar at all for a 0/unknown duration. Confirmed live, real
            // Samsung device, 2026-09-09: a passively mirrored, genuinely 4-minute
            // track showed a flat, empty progress bar despite position advancing
            // correctly underneath it.
            val transport = FakeSystemTransport()
            val player = ComposedPlayer(backend = null)
            player.setup(PlayerConfig())

            val plugin =
                object : MediaSessionPlugin(RecordingTransportCommands(), openTransport = { transport }) {
                    fun publishMirror(
                        item: PlaylistItem,
                        durationMs: Long,
                    ) = publishMirroredItem(item, durationMs)
                }
            player.addPlugin(plugin)

            plugin.publishMirror(DemoItem(), durationMs = 240_000)

            assertEquals(
                240_000,
                transport.lastNowPlaying?.durationMs,
                "the far side's real duration never reached the transport",
            )
            assertFalse(transport.lastNowPlaying?.isLive ?: true, "a known duration was drawn as a live/unknown one")
        }

    @Test
    fun everyAnnouncedMetadataIsEmittedOnThePlayerBus() =
        runTest {
            val wiring: Wiring = wire()
            val seen: MutableList<MediaSessionMetadata> = mutableListOf()
            wiring.player.on(MediaSessionEventKeys.MetadataOnPlayer) { seen += it }

            wiring.player.emit(CoreEvents.Item, ItemChange(item = DemoItem(), index = 0))
            wiring.player.emit(CoreEvents.Item, ItemChange(item = DemoItem(id = "2", title = "Other"), index = 1))

            assertEquals(listOf("Blade Runner 2049", "Other"), seen.map { it.title })
        }

    @Test
    fun theTransportIsReleasedWhenThePlayerGoesAway() =
        runTest {
            // A session that outlives its player is a notification a viewer can
            // press with nothing behind it, and on Android it is also a service that
            // never stops.
            val wiring: Wiring = wire()

            wiring.player.dispose()

            assertTrue(wiring.transport.released, "the transport outlived the player that owned it")
        }
}
