// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.closeFile
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.fileHandleForReadingFromURL
import platform.Foundation.readDataOfLength
import platform.Foundation.seekToFileOffset
import platform.Foundation.setValue
import platform.posix.memcpy
import kotlin.coroutines.resume

private const val READ_TIMEOUT_SECONDS = 10.0
private const val HTTP_OK = 200L
private const val HTTP_PARTIAL = 206L
private const val STREAM_TAG = "#EXT-X-STREAM-INF:"

/** Bytes of a source, asked with the headers of playback. Null when they cannot be read. */
internal suspend fun appleSourceBytes(
	url: NSURL,
	headers: Map<String, String>,
	from: Long,
	length: Int,
): ByteArray? = if (url.fileURL) readFromDisk(url, from, length) else readOverHttp(url, headers, from, length)

/** One empty variant cannot speak for other variants. */
internal suspend fun playlistIsEmpty(
	url: String,
	read: suspend (String) -> String?,
): Boolean {
	val text: String = read(url) ?: return false
	val stream: String = firstStreamOf(text) ?: return isEmptyPlaylist(text)
	val master = NSURL.URLWithString(url)
	val variant = NSURL.URLWithString(stream, relativeToURL = master)
	val allowed = variant?.scheme == master?.scheme || variant?.scheme == "https"
	return allowed && variant?.absoluteString?.let { read(it) }?.let(::isEmptyPlaylist) == true
}

private fun firstStreamOf(text: String): String? {
	val lines = text.lineSequence().map { it.trim() }
	if (lines.count { it.startsWith(STREAM_TAG) } != 1) return null
	return lines.dropWhile { !it.startsWith(STREAM_TAG) }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
}

@OptIn(ExperimentalForeignApi::class)
private fun readFromDisk(
	url: NSURL,
	from: Long,
	length: Int,
): ByteArray? {
	val file: NSFileHandle = NSFileHandle.fileHandleForReadingFromURL(url, null) ?: return null
	file.seekToFileOffset(from.toULong())
	val data: NSData = file.readDataOfLength(length.toULong())
	file.closeFile()
	return bytesOf(data, length)
}

// AVPlayer takes a file over the network only from a server that answers ranges.
private suspend fun readOverHttp(
	url: NSURL,
	headers: Map<String, String>,
	from: Long,
	length: Int,
): ByteArray? =
	suspendCancellableCoroutine { waiting ->
		val request = NSMutableURLRequest(uRL = url)
		request.setTimeoutInterval(READ_TIMEOUT_SECONDS)
		headers.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
		request.setValue("bytes=$from-${from + length - 1}", forHTTPHeaderField = "Range")
		val task =
			NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, _ ->
				val status: Long = (response as? NSHTTPURLResponse)?.statusCode ?: 0L
				val isUsable: Boolean = status == HTTP_PARTIAL || (status == HTTP_OK && from == 0L)
				waiting.resume(data?.takeIf { isUsable }?.let { bytesOf(it, length) })
			}
		waiting.invokeOnCancellation { task.cancel() }
		task.resume()
	}

@OptIn(ExperimentalForeignApi::class)
private fun bytesOf(
	data: NSData,
	most: Int,
): ByteArray? {
	val count: Int = minOf(data.length.toLong(), most.toLong()).toInt()
	if (count == 0) return null
	val bytes = ByteArray(count)
	bytes.usePinned { memcpy(it.addressOf(0), data.bytes, count.toULong()) }
	return bytes
}
