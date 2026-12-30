// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music.keepalive

import kotlin.test.Test
import kotlin.test.assertSame
import tv.nomercy.player.core.plugins.keepalive.NoKeepAliveTone as SilentTone

class ToneImportsTest {
	@Test
	fun theDesktopFactoryKeepsTheSharedSilentOutput() {
		assertSame(SilentTone, defaultKeepAliveTone())
	}
}
