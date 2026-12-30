// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

private const val PAGE_HEADER = 27
private const val FLAGS = 5
private const val SERIAL = 14
private const val CHECKSUM = 22
private const val COUNT = 26
private const val BYTE_MASK = 255
private const val BOS = 2
private const val CRC_POLYNOMIAL = 0x04c11db7
private const val HIGH_BYTE = 24
private const val OPUS_HEADER = "OpusHead"

// A second identification packet in the same logical stream makes the decoder discard pre-skip twice.
// Inspect page tables first. Only a file with a duplicate needs a private playback copy.
internal fun openOpus(
	source: MpvAddress,
	file: File,
): MpvInput =
	RandomAccessFile(file, "r").use { stream ->
		val header = readHeader(stream) ?: return MpvInput(source)
		val duplicates = header.duplicates(stream)
		if (duplicates.isEmpty()) return MpvInput(source)
		stream.correctedInput(source, duplicates)
	}

private fun RandomAccessFile.correctedInput(
	source: MpvAddress,
	duplicates: Map<Long, ByteArray>,
): MpvInput {
	val copy = Files.createTempFile("nomercy-opus-", ".ogg")
	var ready = false
	try {
		Files.newOutputStream(copy).use { output -> copyPages(output, duplicates) }
		ready = true
		return MpvInput(source, copy.toString()) { Files.deleteIfExists(copy) }
	} finally {
		if (!ready) Files.deleteIfExists(copy)
	}
}

private fun readHeader(stream: RandomAccessFile): OpusHeader? {
	val page = stream.pageTable() ?: return null
	val length = page.size - PAGE_HEADER
	if (length != 1 || page[FLAGS].toInt() != BOS) return null
	val packet = ByteArray(page.last().toInt() and BYTE_MASK).also(stream::readFully)
	return OpusHeader(page.serial(), packet).takeIf { packet.decodeToString().startsWith(OPUS_HEADER) }
}

private fun RandomAccessFile.pageTable(): ByteArray? {
	if (length() - filePointer < PAGE_HEADER) return null
	val header = ByteArray(PAGE_HEADER).also(::readFully)
	if (header.decodeToString(0, Int.SIZE_BYTES) != "OggS") return null
	return header + ByteArray(header[COUNT].toInt() and BYTE_MASK).also(::readFully)
}

private fun ByteArray.serial(): Int = ByteBuffer.wrap(this).getInt(SERIAL)

private class OpusHeader(
	val serial: Int,
	val packet: ByteArray,
) {
	fun duplicates(stream: RandomAccessFile): Map<Long, ByteArray> {
		val changes = mutableMapOf<Long, ByteArray>()
		while (stream.filePointer < stream.length()) {
			val start = stream.filePointer
			val table = stream.pageTable() ?: break
			val length = table.drop(PAGE_HEADER).sumOf { it.toInt() and BYTE_MASK }
			val end = stream.filePointer + length
			if (table.serial() == serial && table[FLAGS].toInt() and BOS != 0) return changes
			if (candidate(table)) {
				val data = ByteArray(length).also(stream::readFully)
				record(changes, start, table, data)
			}
			stream.seek(end)
		}
		return changes
	}

	private fun record(
		changes: MutableMap<Long, ByteArray>,
		start: Long,
		table: ByteArray,
		data: ByteArray,
	) {
		val corrected = withoutDuplicate(table, data) ?: return
		changes[start] = corrected
	}

	private fun candidate(table: ByteArray): Boolean =
		table.serial() == serial && table.size > PAGE_HEADER + 1 && packet.size.toByte() in table.drop(PAGE_HEADER)

	private fun withoutDuplicate(
		table: ByteArray,
		data: ByteArray,
	): ByteArray? {
		var offset = 0
		for (index in PAGE_HEADER until table.size) {
			val length = table[index].toInt() and BYTE_MASK
			val boundary = if (index == PAGE_HEADER) table[FLAGS].toInt() and 1 == 0 else table[index - 1].toInt() != -1
			val complete = boundary && length == packet.size
			if (complete && packet.contentEquals(data.copyOfRange(offset, offset + length))) {
				val page = table.removeBytes(index, 1) + data.removeBytes(offset, length)
				page[COUNT]--
				page.updateChecksum()
				return page
			}
			offset += length
		}
		return null
	}
}

private fun ByteArray.removeBytes(
	start: Int,
	length: Int,
): ByteArray = copyOfRange(0, start) + copyOfRange(start + length, size)

private fun ByteArray.updateChecksum() {
	val fields = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
	fields.putInt(CHECKSUM, 0)
	var checksum = 0
	for (byte in this) {
		checksum = checksum xor (byte.toInt() shl HIGH_BYTE)
		repeat(Byte.SIZE_BITS) {
			checksum = (checksum shl 1) xor if (checksum < 0) CRC_POLYNOMIAL else 0
		}
	}
	fields.putInt(CHECKSUM, checksum)
}

private fun RandomAccessFile.copyPages(
	output: OutputStream,
	changes: Map<Long, ByteArray>,
) {
	seek(0)
	val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
	for ((position, page) in changes) {
		copyUntil(output, buffer, position)
		output.write(page)
		val table = requireNotNull(pageTable())
		seek(filePointer + table.drop(PAGE_HEADER).sumOf { it.toInt() and BYTE_MASK })
	}
	copyUntil(output, buffer, length())
}

private fun RandomAccessFile.copyUntil(
	output: OutputStream,
	buffer: ByteArray,
	end: Long,
) {
	while (filePointer < end) {
		val count = minOf(end - filePointer, buffer.size.toLong()).toInt()
		readFully(buffer, 0, count)
		output.write(buffer, 0, count)
	}
}
