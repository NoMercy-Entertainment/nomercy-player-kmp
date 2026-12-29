// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

private const val HEADER_BYTES = 16
private const val SHORT_HEADER_BYTES = 8
private const val TYPE_AT = 4
private const val TYPE_END = 8
private const val SIZE_FOLLOWS = 1L
private const val TOP_BOXES = 32
private const val INDEX_BYTES_MOST = 8L * 1024 * 1024
private const val BYTE_BITS = 8
private const val BYTE_MASK = 0xFFL

/** The sample entries of an encrypted picture and of encrypted sound. */
private val ENCRYPTED_ENTRIES: List<ByteArray> = listOf("encv".encodeToByteArray(), "enca".encodeToByteArray())

/**
 * Whether the index of an mp4 file says that its samples are encrypted. Mirrors the web's
 * `mp4FactsOf`. [read] gives the bytes from a place in the file, fewer at the end, null when
 * they cannot be read. False when the file is no mp4 or has no index to read.
 */
internal suspend fun isProtectedMp4(read: suspend (from: Long, length: Int) -> ByteArray?): Boolean {
	var at = 0L
	var boxes = 0
	var head: ByteArray? = boxAt(read, at)?.takeIf { typeOf(it) == "ftyp" }
	while (head != null && typeOf(head) != "moov") {
		if (++boxes > TOP_BOXES) return false
		at += sizeOfBox(head)
		head = boxAt(read, at)
	}
	val index: ByteArray = head?.takeIf { typeOf(it) == "moov" } ?: return false
	return holdsEncryptedEntry(read(at, sizeOfBox(index).coerceAtMost(INDEX_BYTES_MOST).toInt()))
}

/** The header of the box at [at], null where no whole box starts. */
private suspend fun boxAt(
	read: suspend (from: Long, length: Int) -> ByteArray?,
	at: Long,
): ByteArray? =
	read(at, HEADER_BYTES)?.takeIf { it.size >= SHORT_HEADER_BYTES && sizeOfBox(it) >= SHORT_HEADER_BYTES }

private fun typeOf(head: ByteArray): String = head.decodeToString(TYPE_AT, TYPE_END)

private fun sizeOfBox(head: ByteArray): Long {
	val short: Long = numberAt(head, 0, TYPE_AT)
	val isLong: Boolean = short == SIZE_FOLLOWS && head.size >= HEADER_BYTES
	return if (isLong) numberAt(head, TYPE_END, HEADER_BYTES) else short
}

private fun numberAt(
	bytes: ByteArray,
	from: Int,
	to: Int,
): Long = (from until to).fold(0L) { total, at -> (total shl BYTE_BITS) or (bytes[at].toLong() and BYTE_MASK) }

private fun holdsEncryptedEntry(index: ByteArray?): Boolean {
	if (index == null) return false
	return ENCRYPTED_ENTRIES.any { entry ->
		(0..index.size - entry.size).any { at -> entry.indices.all { index[at + it] == entry[it] } }
	}
}
