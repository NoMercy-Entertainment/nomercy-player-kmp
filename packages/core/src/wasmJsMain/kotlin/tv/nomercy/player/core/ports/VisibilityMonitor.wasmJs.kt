// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

// The browser already stops painting a hidden page, so the engine needs no word about it.
public actual fun defaultVisibilityMonitor(): VisibilityMonitor = AlwaysVisible
