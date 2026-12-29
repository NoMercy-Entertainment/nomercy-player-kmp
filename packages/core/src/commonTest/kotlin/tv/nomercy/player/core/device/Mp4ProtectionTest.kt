// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class Mp4ProtectionTest {
	private fun box(
		type: String,
		body: String,
	): ByteArray {
		val size: Int = 8 + body.length
		val number = ByteArray(4) { (size ushr (8 * (3 - it))).toByte() }
		return number + type.encodeToByteArray() + body.encodeToByteArray()
	}

	private suspend fun isProtected(file: ByteArray): Boolean =
		isProtectedMp4 { from, length ->
			val start: Int = from.toInt().coerceAtMost(file.size)
			file.copyOfRange(start, minOf(start + length, file.size))
		}

	private val start: ByteArray = box("ftyp", "isom0000") + box("mdat", "x".repeat(100))

	@Test
	fun anEncryptedPictureOrSoundEntryInTheIndexIsProtected() =
		runTest {
			assertEquals(true, isProtected(start + box("moov", "....stsd....encv....")))
			assertEquals(true, isProtected(start + box("moov", "....stsd....enca....")))
		}

	@Test
	fun aClearIndexIsNotAndNeitherIsAFileThatIsNoMp4() =
		runTest {
			assertEquals(false, isProtected(start + box("moov", "....stsd....avc1....")))
			assertEquals(false, isProtected("an error page, encv".encodeToByteArray()))
			assertEquals(false, isProtected(start))
			assertEquals(false, isProtectedMp4 { _, _ -> null })
		}
}
