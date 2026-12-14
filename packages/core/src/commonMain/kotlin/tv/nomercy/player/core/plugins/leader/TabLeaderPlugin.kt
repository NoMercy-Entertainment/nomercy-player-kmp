// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.leader

import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.ActionSource
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugin.TransportCommands
import tv.nomercy.player.core.plugin.VolumeCommands
import tv.nomercy.player.core.ports.InProcessLeaderLock
import tv.nomercy.player.core.ports.LeaderLock
import tv.nomercy.player.core.ports.LeaderLockRequest

public enum class LeaderLostAction {
    // Stop. The default, and what a viewer expects when they start something
    // else playing.
    PAUSE,

    // Keep going silently. For a player that should stay buffered and ready to
    // take over again.
    MUTE,
}

public data class TabLeaderOptions(
    val onLost: LeaderLostAction = LeaderLostAction.PAUSE,
    // Whether returning to the screen tries to take leadership back. The web
    // plugin listens to `visibilitychange`; here it is the same core event the
    // rest of the library reacts to.
    val handoffOnVisible: Boolean = true,
    // Null takes [DEFAULT_LEADER_LOCK_KEY], which every player in the app
    // shares. Name a key to elect per screen, server or content item instead.
    val lockKey: String? = null,
    // True: a play() in a player that does not lead takes the lock. False: that play gets [onLost].
    val takeOverOnPlay: Boolean = false,
    // Players with the same scope and lock key lead and lose together. Null: one scope for all.
    val scope: String? = null,
)

/**
 * One scope at a time.
 *
 * The same `tab-leader` id the web plugin has, and the same shape: this player
 * queues for a named lock, plays while its [TabLeaderOptions.scope] holds it, and
 * does what [TabLeaderOptions.onLost] says when the scope gives it up. Whoever is
 * next in the queue is handed the lock the moment it is released.
 *
 * What "at a time" spans is the [LeaderLock]'s business, not this plugin's. The
 * web elects across browser tabs because that is the scope a browser can offer;
 * the default here is [InProcessLeaderLock], which elects among the players in
 * one app. A consumer on a platform that arbitrates centrally — Android's audio
 * focus — implements the port over that and gets election across apps with no
 * change here.
 *
 * A null lock is the web plugin's unsupported branch: [TabLeaderEvents.Unsupported]
 * goes out once and the plugin does nothing else. Playback is never blocked by
 * a leadership scheme that could not run.
 */
@Suppress("TooManyFunctions")
public open class TabLeaderPlugin(
    private val commands: TransportCommands,
    private val volume: VolumeCommands,
    private val lock: LeaderLock? = InProcessLeaderLock.Shared,
    private val opts: TabLeaderOptions = TabLeaderOptions(),
) : Plugin<TabLeaderOptions>() {
    public companion object Manifest : PluginManifest {
        override val id: String = "tab-leader"

        // Two, matching the web plugin this mirrors.
        override val version: String = "2.0.0"
    }

    override val manifest: PluginManifest get() = Manifest

    override val options: TabLeaderOptions get() = opts

    private var leader: Boolean = false
    private var pending: LeaderLockRequest? = null
    private var stealing: Boolean = false

    /** Whether this player, or another player of its scope, holds the lock. */
    public fun isLeader(): Boolean = leader || groups[groupId()]?.leads() == true

    override fun use() {
        if (lock == null) {
            emit(TabLeaderEvents.Unsupported, Unit)
            return
        }

        if (opts.handoffOnVisible) {
            on(CoreEvents.VisibilityVisible) { takeOver() }
        }

        group().members += this

        // beforePlay only: the engine's own play carries no user source, so a remote one looks like a user's.
        on(CoreEvents.BeforePlay) { event ->
            if (opts.takeOverOnPlay && event.data.source != ActionSource.REMOTE) takeOver()
        }
        on(CoreEvents.Play) {
            if (!isLeader() && !group().takingOver) applyLost()
        }

        requestLock()
    }

    /**
     * Ask for the lock, or keep the request already outstanding.
     *
     * Calling it while a request is in flight does nothing rather than starting
     * a second one: two places in the same queue would leave the loser holding
     * a request nobody releases, and the queue behind it never moves again.
     */
    public fun requestLock() {
        val authority: LeaderLock =
            lock ?: run {
                emit(TabLeaderEvents.Unsupported, Unit)
                return
            }
        if (pending != null) return

        hold(authority.request(lockKey()) { acquired() })
    }

    /** Take the lock from the player that leads now; one player takes it for every player of its scope. */
    public fun takeOver() {
        val authority: LeaderLock = lock ?: return
        val group: LeaderGroup = group()
        if (isLeader() || group.takingOver) return

        group.takingOver = true
        stealing = true
        val queued: LeaderLockRequest? = pending
        val taken: LeaderLockRequest? = authority.steal(lockKey()) { acquired() }

        if (taken == null) {
            stealing = false
            group.takingOver = false
            requestLock()
            return
        }

        queued?.release()
        hold(taken)
    }

    /**
     * Give the lock up so whoever is next can have it, and do what
     * [TabLeaderOptions.onLost] says.
     *
     * The action only runs if this player was actually the leader. Withdrawing
     * a request that never came up is not losing anything, and pausing for it
     * would stop a player that had been told to wait its turn and had.
     */
    public fun releaseLock() {
        val request: LeaderLockRequest = pending ?: return
        val wasLeader: Boolean = leader

        pending = null
        leader = false
        if (stealing) {
            stealing = false
            groups[groupId()]?.takingOver = false
        }

        // Announced before the lock moves on, so the next holder's events come after these.
        if (wasLeader) {
            emit(TabLeaderEvents.LeaderReleased, Unit)
            applyLost()
        }

        request.release()
    }

    /**
     * The key this player queues on.
     *
     * Open so a consumer can derive it from something the options cannot hold —
     * the server the item came from, the account watching — without every
     * caller having to pass a function in.
     */
    protected open fun lockKey(): String = opts.lockKey ?: DEFAULT_LEADER_LOCK_KEY

    // Left first, so a player of this scope that gets the lock next does not report back to this one.
    override fun dispose() {
        leaveGroup()
        releaseLock()
    }

    private fun hold(request: LeaderLockRequest) {
        pending = request
        request.onStolen { stolen(request) }
    }

    private fun acquired() {
        val group: LeaderGroup = group()
        val ledBefore: Boolean = group.leads()

        group.takingOver = false
        stealing = false
        leader = true
        emit(TabLeaderEvents.LeaderAcquired, Unit)

        if (!ledBefore) tellOthers { it.emit(TabLeaderEvents.LeaderAcquired, Unit) }
    }

    // Waits in line again, so this scope leads once the one that took over is gone.
    private fun stolen(request: LeaderLockRequest) {
        if (pending !== request || !leader) return

        pending = null
        leader = false
        lost()
        tellOthers { it.lost() }
        requestLock()
    }

    private fun lost() {
        emit(TabLeaderEvents.LeaderReleased, Unit)
        applyLost()
    }

    // The pause is remote: another player caused it, so a sync plugin must not send it on.
    private fun applyLost() {
        when (opts.onLost) {
            LeaderLostAction.MUTE -> volume.mute()
            LeaderLostAction.PAUSE -> commands.pause(ActionSource.REMOTE)
        }
    }

    private fun groupId(): LeaderGroupId = LeaderGroupId(lock, opts.scope, lockKey())

    private fun group(): LeaderGroup = groups.getOrPut(groupId()) { LeaderGroup() }

    private fun leaveGroup() {
        val id: LeaderGroupId = groupId()
        val group: LeaderGroup = groups[id] ?: return

        group.members -= this
        if (group.members.isEmpty()) groups.remove(id)
    }

    private fun LeaderGroup.leads(): Boolean = members.any { it.leader }

    private fun tellOthers(tell: (TabLeaderPlugin) -> Unit) {
        group().members.filter { it !== this }.forEach(tell)
    }
}

// The players that lead and lose together. By lock too: two locks are two authorities.
private data class LeaderGroupId(
    val lock: LeaderLock?,
    val scope: String?,
    val key: String,
)

private class LeaderGroup {
    val members: MutableSet<TabLeaderPlugin> = mutableSetOf()

    // A member is taking the lock right now.
    var takingOver: Boolean = false
}

private val groups: MutableMap<LeaderGroupId, LeaderGroup> = mutableMapOf()

/** Shared by every player in the app. */
public const val DEFAULT_LEADER_LOCK_KEY: String = "nomercy-player-leader"
