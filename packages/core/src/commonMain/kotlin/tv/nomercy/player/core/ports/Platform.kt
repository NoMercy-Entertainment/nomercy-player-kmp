// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.device.DeviceHost

// The host platform, as far as the player needs to know it.
//
// Four things every platform has and two only some do. Fullscreen and
// picture-in-picture are nullable rather than universally-implemented no-ops,
// so a chrome asking for them gets an honest absent instead of a control that
// silently does nothing.
public interface Platform {
	public val wakeLock: WakeLock
	public val network: NetworkMonitor
	public val visibility: VisibilityMonitor
	public val capabilities: CapabilitiesProbe

	public val fullscreen: FullscreenController? get() = null
	public val pip: PipController? get() = null

	// Null where sound cannot be routed from here. A chrome asking for a picker
	// has to be able to tell "no other outputs" from "this platform does not let
	// me ask", and a no-op returning an empty list would say the first when it
	// meant the second.
	public val audioOutput: AudioOutputRouter? get() = null

	// Null where nobody asks the hardware yet: every verdict is then "not known".
	public val deviceHost: DeviceHost? get() = null
}

public expect fun defaultPlatform(): Platform

/** The engine owns its route. A platform shared by two players must never hold either engine. */
internal interface EnginePlatform : Platform
