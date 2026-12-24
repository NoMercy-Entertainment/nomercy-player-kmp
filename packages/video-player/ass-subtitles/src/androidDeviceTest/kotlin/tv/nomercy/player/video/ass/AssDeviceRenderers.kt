// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import tv.nomercy.player.video.subtitles.AssRenderer

internal fun nativeRenderer(): AssRenderer = checkNotNull(newTestRenderer())

// A native renderer draws straight to the texture and leaves no CPU pixels to read.
// Any other renderer takes the composited path, so a wrapper selects that path.
internal fun compositedRenderer(): AssRenderer = object : AssRenderer by nativeRenderer() {}
