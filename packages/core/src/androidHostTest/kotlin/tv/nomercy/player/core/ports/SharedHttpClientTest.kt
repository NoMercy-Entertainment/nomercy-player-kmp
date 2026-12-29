// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Every OkHttpClient built from scratch creates its own SSL context, which cost
 * 428 ms and 333 ms on the main thread of an SM-A137F during one playback
 * start. The library builds every client from one shared base instead.
 */
class SharedHttpClientTest {
	@Test
	fun derivedClientsShareTheSslSetupAndConnectionPool() {
		val first = SharedHttpClient.derive { readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS) }
		val second = SharedHttpClient.derive { }

		assertSame(first.sslSocketFactory, second.sslSocketFactory)
		assertSame(first.connectionPool, second.connectionPool)
		assertEquals(TimeUnit.SECONDS.toMillis(READ_TIMEOUT_S).toInt(), first.readTimeoutMillis)
	}

	@Test
	fun noLibraryCodeBuildsAClientFromScratch() {
		val sources: List<File> =
			File("src/androidMain/kotlin")
				.walkTopDown()
				.filter { it.extension == "kt" }
				.toList()
		// A walk over the wrong folder finds no offenders either.
		assertTrue("did not find the library sources", sources.any { it.name == SHARED_CLIENT })

		val fromScratch = Regex("""\bOkHttpClient(\.Builder)?\(\)""")
		val offenders: List<String> =
			sources
				.filter { it.name != SHARED_CLIENT && fromScratch.containsMatchIn(it.readText()) }
				.map { it.name }
		assertEquals(emptyList<String>(), offenders)
	}

	private companion object {
		const val READ_TIMEOUT_S = 5L
		const val SHARED_CLIENT = "SharedHttpClient.kt"
	}
}
