// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Discovery, its service name, the wake lock and the scan belong to the
 * library's own local-network transport. An app that does not choose it, and
 * casts over Google Cast, gets none of them.
 */
class CastLocalNetworkUseTest {
	// cast-behavior 55
	@Test
	fun onlyTheLocalNetworkTransportTouchesDiscoveryAndItsLock() {
		val users: List<String> =
			listOf("core", "video-player", "music-player")
				.flatMap(::mainSources)
				.filter { LOCAL_NETWORK.containsMatchIn(it.readText()) }
				.map { it.name }
				.sorted()

		assertTrue(users.isNotEmpty(), "no source was read")
		assertEquals(emptyList(), users - OWN_TRANSPORT)
	}

	private fun mainSources(module: String): List<File> =
		File("../$module/src")
			.listFiles()
			.orEmpty()
			.filter { it.name.endsWith("Main") }
			.flatMap { set -> set.walkTopDown().filter { it.extension == "kt" }.toList() }

	private companion object {
		val LOCAL_NETWORK =
			Regex(
				"NsdManager|createMulticastLock|defaultDeviceDiscovery\\(|defaultCastWaker\\(|" +
					"NsdDeviceDiscovery\\(|ChromecastCastWaker\\(|_nomercy",
			)

		// The seam, its platform answers, and videoCastPlugin, which an app calls to choose this transport.
		val OWN_TRANSPORT: Set<String> =
			setOf(
				"CastPlatform.kt",
				"CastPlatform.android.kt",
				"CastPlatform.apple.kt",
				"CastPlatform.jvm.kt",
				"CastPlatform.wasmJs.kt",
				"CastVideo.kt",
				"ChromecastCastWaker.kt",
				"DeviceDiscovery.kt",
				"NsdDeviceDiscovery.kt",
			)
	}
}
