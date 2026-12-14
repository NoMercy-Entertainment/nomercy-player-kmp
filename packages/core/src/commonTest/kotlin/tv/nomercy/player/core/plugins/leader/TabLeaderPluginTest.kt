// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.leader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.BeforeEvent
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlaySource
import tv.nomercy.player.core.events.Subscription
import tv.nomercy.player.core.player.ActionOptions
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugin.PlayerTransportCommands
import tv.nomercy.player.core.plugin.PlayerVolumeCommands
import tv.nomercy.player.core.plugin.TransportCommands
import tv.nomercy.player.core.plugin.VolumeCommands
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.InProcessLeaderLock
import tv.nomercy.player.core.ports.LeaderLock
import tv.nomercy.player.core.ports.LeaderLockRequest
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.FakePlayer
import tv.nomercy.player.testing.TestItem
import tv.nomercy.player.testing.testPlugin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TabLeaderPluginTest {
    @Test
    fun theFirstPlayerToAskHoldsTheLock() =
        runTest {
            val lock = InProcessLeaderLock()
            val commands = RecordingCommands()
            val plugin = TabLeaderPlugin(commands, commands, lock)

            testPlugin(plugin, FakePlayer(scope = this)) { _, _ ->
                assertTrue(plugin.isLeader())
            }
        }

    // The whole point of the plugin: the second player waits, and takes over the
    // moment the first lets go. A queue that granted both would leave two
    // players sounding at once, which is the bug this exists to prevent.
    @Test
    fun theSecondPlayerWaitsAndIsHandedTheLockWhenTheFirstReleases() =
        runTest {
            val lock = InProcessLeaderLock()
            val first = RecordingCommands()
            val second = RecordingCommands()
            val leading = TabLeaderPlugin(first, first, lock, scoped("a"))
            val waiting = TabLeaderPlugin(second, second, lock, scoped("b"))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(waiting, FakePlayer(scope = this)) { _, _ ->

                    assertTrue(leading.isLeader())
                    assertFalse(waiting.isLeader())

                    leading.releaseLock()

                    assertFalse(leading.isLeader())
                    assertTrue(waiting.isLeader())
                    assertEquals(listOf("pause:remote"), first.calls)
                }
            }
        }

    // Withdrawing a request that never came up is not losing anything. Pausing
    // for it would stop a player that had been told to wait its turn and had.
    @Test
    fun aWaitingPlayerThatGivesUpIsNotPaused() =
        runTest {
            val lock = InProcessLeaderLock()
            val first = RecordingCommands()
            val second = RecordingCommands()
            val leading = TabLeaderPlugin(first, first, lock, scoped("a"))
            val waiting = TabLeaderPlugin(second, second, lock, scoped("b"))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(waiting, FakePlayer(scope = this)) { _, _ ->

                    waiting.releaseLock()

                    assertEquals(emptyList(), second.calls)
                    assertTrue(leading.isLeader(), "the holder keeps the lock a waiter gave up on")
                }
            }
        }

    @Test
    fun theMuteActionSilencesRatherThanStopping() =
        runTest {
            val lock = InProcessLeaderLock()
            val commands = RecordingCommands()
            val options = TabLeaderOptions(onLost = LeaderLostAction.MUTE)
            val plugin = TabLeaderPlugin(commands, commands, lock, options)

            testPlugin(plugin, FakePlayer(scope = this)) { _, _ ->
                plugin.releaseLock()

                assertEquals(listOf("mute"), commands.calls)
            }
        }

    // Coming back to the screen asks for the lock again. Without it a player
    // that lost leadership in the background stays silent forever, and the
    // viewer's only fix is to leave the screen and come back — which is what
    // they just did.
    @Test
    fun becomingVisibleAsksForTheLockAgain() =
        runTest {
            val lock = InProcessLeaderLock()
            val first = RecordingCommands()
            val second = RecordingCommands()
            val leading = TabLeaderPlugin(first, first, lock, scoped("a"))
            val returning = TabLeaderPlugin(second, second, lock, scoped("b"))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(returning, FakePlayer(scope = this)) { player, _ ->

                    returning.releaseLock()
                    assertFalse(returning.isLeader())

                    player.emit(CoreEvents.VisibilityVisible, Unit)
                    leading.releaseLock()

                    assertTrue(returning.isLeader())
                }
            }
        }

    // A platform with no leadership authority says so once and gets out of the
    // way. Blocking playback because an election could not run would be the
    // library deciding a policy the consumer never asked for.
    @Test
    fun noLockMeansUnsupportedAndNothingElse() =
        runTest {
            val commands = RecordingCommands()
            val plugin = TabLeaderPlugin(commands, commands, lock = null)

            testPlugin(plugin, FakePlayer(scope = this)) { player, _ ->
                var unsupported = 0
                val watching: Subscription = player.on(TabLeaderEvents.UnsupportedOnPlayer) { unsupported += 1 }

                plugin.requestLock()
                watching.dispose()

                assertFalse(plugin.isLeader())
                assertEquals(1, unsupported)
                assertEquals(emptyList(), commands.calls)
            }
        }

    @Test
    fun twoPlayersInOneScopeLeadTogether() =
        runTest {
            val lock = InProcessLeaderLock()
            val music = RecordingCommands()
            val video = RecordingCommands()
            val musicLeader = TabLeaderPlugin(music, music, lock)
            val videoLeader = TabLeaderPlugin(video, video, lock)

            testPlugin(musicLeader, FakePlayer(scope = this)) { _, _ ->
                testPlugin(videoLeader, FakePlayer(scope = this)) { player, _ ->
                    playLike(player)

                    assertTrue(musicLeader.isLeader())
                    assertTrue(videoLeader.isLeader())
                    assertEquals(emptyList(), video.calls)
                }
            }
        }

    @Test
    fun theScopeKeepsTheLockWhenOneOfItsPlayersIsDisposed() =
        runTest {
            val lock = InProcessLeaderLock()
            val commands = RecordingCommands()
            val music = TabLeaderPlugin(commands, commands, lock, scoped("a"))
            val video = TabLeaderPlugin(commands, commands, lock, scoped("a"))
            val other = TabLeaderPlugin(commands, commands, lock, scoped("b"))
            val musicPlayer = FakePlayer(scope = this)
            val videoPlayer = FakePlayer(scope = this)
            val otherPlayer = FakePlayer(scope = this)

            musicPlayer.plugins.register(music, null)
            videoPlayer.plugins.register(video, null)
            otherPlayer.plugins.register(other, null)

            musicPlayer.dispose()
            assertTrue(video.isLeader())
            assertFalse(other.isLeader())

            videoPlayer.dispose()
            assertTrue(other.isLeader())
            otherPlayer.dispose()
        }

    @Test
    fun aPlayInAPlayerThatIsNotTheLeaderIsPausedAsARemoteAction() =
        runTest {
            val lock = InProcessLeaderLock()
            val first = RecordingCommands()
            val second = RecordingCommands()
            val leading = TabLeaderPlugin(first, first, lock, scoped("a"))
            val other = TabLeaderPlugin(second, second, lock, scoped("b"))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(other, FakePlayer(scope = this)) { player, _ ->
                    playLike(player)

                    assertTrue(leading.isLeader())
                    assertFalse(other.isLeader())
                    assertTrue("pause:remote" in second.calls, "got ${second.calls}")
                }
            }
        }

    @Test
    fun takeOverOnPlayTakesTheLockAndPausesEveryPlayerOfTheOldScope() =
        runTest {
            val lock = InProcessLeaderLock()
            val music = RecordingCommands()
            val video = RecordingCommands()
            val fresh = RecordingCommands()
            val musicLeader = TabLeaderPlugin(music, music, lock, scoped("a", takeOverOnPlay = true))
            val videoLeader = TabLeaderPlugin(video, video, lock, scoped("a", takeOverOnPlay = true))
            val starting = TabLeaderPlugin(fresh, fresh, lock, scoped("b", takeOverOnPlay = true))

            testPlugin(musicLeader, FakePlayer(scope = this)) { _, _ ->
                testPlugin(videoLeader, FakePlayer(scope = this)) { _, _ ->
                    testPlugin(starting, FakePlayer(scope = this)) { player, _ ->
                        playLike(player)

                        assertTrue(starting.isLeader())
                        assertEquals(emptyList(), fresh.calls)
                        assertFalse(musicLeader.isLeader())
                        assertFalse(videoLeader.isLeader())
                        assertEquals(listOf("pause:remote"), music.calls)
                        assertEquals(listOf("pause:remote"), video.calls)
                    }
                }
            }
        }

    // The engine's own play has no user source, so neither it nor a remote play may move the lock.
    @Test
    fun aRemotePlayNeverTakesTheLock() =
        runTest {
            val lock = InProcessLeaderLock()
            val first = RecordingCommands()
            val second = RecordingCommands()
            val leading = TabLeaderPlugin(first, first, lock, scoped("a", takeOverOnPlay = true))
            val other = TabLeaderPlugin(second, second, lock, scoped("b", takeOverOnPlay = true))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(other, FakePlayer(scope = this)) { player, _ ->
                    playLike(player, ActionSource.REMOTE)

                    assertTrue(leading.isLeader())
                    assertFalse(other.isLeader())
                    assertTrue("pause:remote" in second.calls, "got ${second.calls}")
                    assertEquals(emptyList(), first.calls)
                }
            }
        }

    @Test
    fun takeOverTakesTheLockAndTheOldLeaderWaitsInLineAgain() =
        runTest {
            val lock = InProcessLeaderLock()
            val first = RecordingCommands()
            val second = RecordingCommands()
            val old = TabLeaderPlugin(first, first, lock, scoped("a"))
            val taker = TabLeaderPlugin(second, second, lock, scoped("b"))

            testPlugin(old, FakePlayer(scope = this)) { _, _ ->
                testPlugin(taker, FakePlayer(scope = this)) { _, _ ->
                    taker.takeOver()

                    assertTrue(taker.isLeader())
                    assertFalse(old.isLeader())
                    assertEquals(listOf("pause:remote"), first.calls)
                }

                assertTrue(old.isLeader(), "the old leader leads again once the taker is gone")
            }
        }

    @Test
    fun becomingVisibleTakesTheLockFromTheCurrentLeader() =
        runTest {
            val lock = InProcessLeaderLock()
            val commands = RecordingCommands()
            val leading = TabLeaderPlugin(commands, commands, lock, scoped("a"))
            val shown = TabLeaderPlugin(commands, commands, lock, scoped("b"))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(shown, FakePlayer(scope = this)) { player, _ ->
                    player.emit(CoreEvents.VisibilityVisible, Unit)

                    assertTrue(shown.isLeader())
                    assertFalse(leading.isLeader())
                }
            }
        }

    // A consumer's own lock may be unable to steal; the player then keeps its place in the queue.
    @Test
    fun aLockThatCannotStealLeavesThePlayerWaiting() =
        runTest {
            val lock = QueueOnlyLock(InProcessLeaderLock())
            val commands = RecordingCommands()
            val leading = TabLeaderPlugin(commands, commands, lock, scoped("a"))
            val waiting = TabLeaderPlugin(commands, commands, lock, scoped("b"))

            testPlugin(leading, FakePlayer(scope = this)) { _, _ ->
                testPlugin(waiting, FakePlayer(scope = this)) { _, _ ->
                    waiting.takeOver()
                    assertTrue(leading.isLeader())
                    assertFalse(waiting.isLeader())

                    leading.releaseLock()
                    assertTrue(waiting.isLeader())
                }
            }
        }

    // A steal that is never granted must not switch the play guard off for good.
    @Test
    fun givingUpAnUngrantedTakeOverGuardsPlayAgain() =
        runTest {
            val commands = RecordingCommands()
            val plugin = TabLeaderPlugin(commands, commands, NeverGrantingLock())

            testPlugin(plugin, FakePlayer(scope = this)) { player, _ ->
                plugin.takeOver()
                plugin.releaseLock()
                playLike(player)

                assertTrue("pause:remote" in commands.calls, "got ${commands.calls}")
            }
        }

    // The play event goes out before the engine is told to play, so the pause must still win.
    @Test
    fun aPlayOnARealPlayerThatDoesNotLeadEndsPaused() =
        runTest {
            val lock = InProcessLeaderLock()
            val commands = RecordingCommands()
            val leading = TabLeaderPlugin(commands, commands, lock, scoped("a"))
            val eager = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
            val backend = FakeMediaBackend()
            val player = ComposedPlayer(backend = backend, scope = backgroundScope)
            player.setup(PlayerConfig())
            player.queue(listOf(TestItem("a")))
            val other =
                TabLeaderPlugin(
                    PlayerTransportCommands(player, eager),
                    PlayerVolumeCommands(player, eager),
                    lock,
                    scoped("b"),
                )

            val leadingPlayer = FakePlayer(scope = this)
            leadingPlayer.plugins.register(leading, null)
            player.addPlugin(other)
            val calls: MutableList<String> = mutableListOf()
            backend.on(CanonicalBackendEvent.PLAY) { calls += "play" }
            backend.on(CanonicalBackendEvent.PAUSE) { calls += "pause" }

            eager.launch { player.play() }
            testScheduler.runCurrent()

            assertEquals(PlayState.PAUSED, player.state().playState)
            assertEquals("pause", calls.lastOrNull(), "engine calls: $calls")
            player.removePlugin(other)
            leadingPlayer.dispose()
        }
}

private fun scoped(
    scope: String,
    takeOverOnPlay: Boolean = false,
): TabLeaderOptions = TabLeaderOptions(scope = scope, takeOverOnPlay = takeOverOnPlay)

// The events of one real play(): the guard, the play, then the engine's own play.
private fun playLike(
    player: FakePlayer,
    source: String? = null,
) {
    player.emit(CoreEvents.BeforePlay, BeforeEvent(ActionOptions(source = source)))
    player.emit(CoreEvents.Play, PlaySource(source))
    player.emit(CoreEvents.Play, PlaySource(ActionSource.BACKEND_SETTLE))
}

private class QueueOnlyLock(
    private val inner: LeaderLock,
) : LeaderLock {
    override fun request(
        key: String,
        onGranted: () -> Unit,
    ): LeaderLockRequest = inner.request(key, onGranted)
}

private class NeverGrantingLock : LeaderLock {
    override fun request(
        key: String,
        onGranted: () -> Unit,
    ): LeaderLockRequest = Ungranted

    override fun steal(
        key: String,
        onGranted: () -> Unit,
    ): LeaderLockRequest = Ungranted

    private object Ungranted : LeaderLockRequest {
        override fun release() = Unit
    }
}

private class RecordingCommands :
    TransportCommands,
    VolumeCommands {
    val calls: MutableList<String> = mutableListOf()

    override fun play() {
        calls += "play"
    }

    override fun pause() {
        calls += "pause"
    }

    override fun pause(source: String) {
        calls += "pause:$source"
    }

    override fun stop() {
        calls += "stop"
    }

    override fun seekTo(positionMs: Long) {
        calls += "seekTo:$positionMs"
    }

    override fun next() {
        calls += "next"
    }

    override fun previous() {
        calls += "previous"
    }

    override fun volume(level: Int) {
        calls += "volume:$level"
    }

    override fun mute() {
        calls += "mute"
    }

    override fun unmute() {
        calls += "unmute"
    }
}
