// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The vendored player scenarios are the ones of the contract repo: none edited, added or lost here. */
class PlayerScenarioLockTest {
	@Test
	fun theSharedScenarioFilesMatchTheLockOfTheLastSync() {
		val lock = Json.parseToJsonElement(File("scenarios/player.lock.json").readText()).jsonObject
		val locked: Map<String, String> =
			lock.getValue("files").jsonObject.mapValues { it.value.jsonPrimitive.content }
		val here: Map<String, String> =
			File("scenarios/player")
				.listFiles()
				.orEmpty()
				.associate { it.name to sha256(it.readText().replace("\r\n", "\n")) }

		assertEquals(locked, here)
	}

	private fun sha256(text: String): String =
		MessageDigest
			.getInstance("SHA-256")
			.digest(text.encodeToByteArray())
			.joinToString("") { "%02x".format(it) }
}
