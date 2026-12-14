// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

/**
 * What the cast sender reports.
 *
 * [RemoteState] carries the position because the receiver becomes the clock the
 * moment casting starts: the local player is paused and its own time is frozen
 * at whatever it was when the session began, so a chrome reading the local clock
 * shows a stopped timer over a film that is playing across the room.
 */
public sealed interface CastSenderEvents {
    /** A cast device can be reached (show the cast button) or not (hide it). The web's `cast:availability`. */
    public data class Availability(
        val available: Boolean,
    ) : CastSenderEvents

    public data class Connected(
        val deviceName: String,
    ) : CastSenderEvents

    public data object Disconnected : CastSenderEvents

    /** [reason] is set when the receiver itself reported the failure (a load or play error on the TV). */
    public data class Failed(
        val error: Throwable,
        val reason: String? = null,
    ) : CastSenderEvents

    public data class RemoteState(
        val time: Double,
        val state: CastPlaybackState,
    ) : CastSenderEvents

    public data class MediaChanged(
        val contentId: String,
    ) : CastSenderEvents

    /**
     * Casting cannot work here, and why.
     *
     * A reason rather than a bare flag: no receiver framework, no network
     * permission, and a device that has simply never seen a receiver are three
     * different things, and a chrome hiding the button for all three tells the
     * viewer nothing about which.
     */
    public data class Unsupported(
        val reason: String,
    ) : CastSenderEvents
}

public enum class CastPlaybackState(
    public val id: String,
) {
    PLAYING("playing"),
    PAUSED("paused"),
    BUFFERING("buffering"),

    /** The receiver finished the item, so the player can move its queue on. */
    ENDED("ended"),
}

/** What a receiver reports to a routing subclass: its clock moved, it paused or played, or the item ended. */
public enum class CastRemoteChange(
    public val id: String,
) {
    TIME("time"),
    PAUSED("paused"),
    ENDED("ended"),
}

/** One cast session, seen from the player; a routing subclass drives the receiver through it. */
public interface CastRemoteSession {
    /** The receiver's last reported position, in seconds. */
    public fun currentTime(): Double

    public fun isPaused(): Boolean

    /** True when the receiver already plays the player's current item. */
    public fun playsCurrentItem(): Boolean

    public suspend fun play()

    public suspend fun pause()

    public suspend fun seek(seconds: Double)

    /** Load the player's current item on the receiver. */
    public suspend fun loadCurrentItem(
        startTime: Double,
        autoplay: Boolean,
    )

    /** Returns the unsubscribe call. */
    public fun onChange(listener: (CastRemoteChange) -> Unit): () -> Unit
}
