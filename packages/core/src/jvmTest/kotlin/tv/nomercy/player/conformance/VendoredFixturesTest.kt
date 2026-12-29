// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.conformance

import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Each package carries its own copy of the contract, so an edit to one copy
// must fail here. The sync script writes the lock.
class VendoredFixturesTest {
	private fun sha256(path: String): String {
		val file = File(path)
		assertTrue(file.exists(), "no vendored file at ${file.absolutePath} — run tools/sync-conformance.sh")

		return MessageDigest
			.getInstance("SHA-256")
			.digest(file.readBytes())
			.joinToString("") { "%02x".format(it) }
	}

	private fun locked(path: String): String {
		val file = File(path)
		assertTrue(file.exists(), "no ${file.name} — run tools/sync-conformance.sh")
		return file.readText().trim()
	}

	@Test
	fun theVendoredContractIsTheOneThatWasSynced() {
		assertEquals(
			locked("contract.lock"),
			sha256("contract/contract.json"),
			"the vendored contract does not match contract.lock — it was edited, or the sync did not run",
		)
	}
}
