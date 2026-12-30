// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.events.SubtitleStyle

public interface SubtitleStyleStore {
	public suspend fun load(): SubtitleStyle?

	public suspend fun save(style: SubtitleStyle)

	public suspend fun clear()
}
