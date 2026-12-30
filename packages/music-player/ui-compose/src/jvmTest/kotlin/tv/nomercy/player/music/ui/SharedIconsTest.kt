// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.ui

import kotlin.test.Test
import kotlin.test.assertSame
import tv.nomercy.player.ui.FluentIcons as SharedIcons

class SharedIconsTest {
	@Test
	fun thePlayerAndTheSharedPaletteReturnOneGlyph() {
		assertSame(SharedIcons.ShareHover, FluentIcons.ShareHover)
	}
}
