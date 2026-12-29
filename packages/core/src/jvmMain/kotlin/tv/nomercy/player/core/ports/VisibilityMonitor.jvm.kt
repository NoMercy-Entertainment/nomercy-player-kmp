// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

// A desktop window that is covered or minimized keeps playing, and the engine keeps its picture.
public actual fun defaultVisibilityMonitor(): VisibilityMonitor = AlwaysVisible
