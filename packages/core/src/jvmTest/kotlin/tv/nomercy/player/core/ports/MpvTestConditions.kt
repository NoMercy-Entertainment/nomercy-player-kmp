// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider

private const val POLL_MS: Long = 20

// A test that cannot run is reported as skipped, never as passed.
internal fun assumeLibMpv() {
	val reason: String? = MpvVideoEngineProvider.whyUnavailable()
	assumeTrue("libmpv unavailable: $reason", reason == null)
}

internal fun assumedProperty(name: String): String {
	val value: String? = System.getProperty(name)
	assumeTrue("no -D$name", value != null)

	return checkNotNull(value)
}

// Returns at the budget too; the assertion after it says what never happened.
internal suspend fun awaitUpTo(
	budgetMs: Long,
	done: () -> Boolean,
) {
	withTimeoutOrNull(budgetMs) {
		while (!done()) delay(POLL_MS)
	}
}
