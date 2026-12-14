// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.io.File
import java.util.concurrent.ConcurrentHashMap

// The covers another process asked for, kept as small JPEG files.
//
// A file rather than bytes in memory, because the reader is another process:
// the Bluetooth stack and Android Auto are handed a file descriptor, and a
// plain file is the one kind every reader handles the same way.
//
// [fetch] gets the image and [toJpeg] shrinks it; both answer null when they
// cannot. They are passed in so the rules here (fetch once, never hand out a
// broken file, stay small) are tested without a server or an image decoder.
internal class ArtworkFiles(
    private val directory: File,
    private val fetch: (url: String) -> ByteArray?,
    private val toJpeg: (ByteArray) -> ByteArray?,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // One fetch per cover: the notification and the car ask for the same one
    // at the same moment.
    private val inFlight = ConcurrentHashMap<String, Any>()

    // [url] is asked only when the file is not there yet. A cover already on
    // disk is served even when its link is forgotten, which is what a car
    // resuming after the process restarted asks for.
    fun fileFor(
        key: String,
        url: () -> String?,
    ): File? {
        if (!ArtworkLinks.isKey(key)) return null
        val file = File(directory, "$key.jpg")
        val lock: Any = inFlight.getOrPut(key) { Any() }
        try {
            return synchronized(lock) { existing(file) ?: fetched(file, url()) }
        } finally {
            inFlight.remove(key, lock)
        }
    }

    private fun existing(file: File): File? {
        if (!file.isFile || file.length() == 0L) return null
        file.setLastModified(clock())
        return file
    }

    private fun fetched(
        file: File,
        url: String?,
    ): File? {
        val jpeg: ByteArray? = url?.let(fetch)?.let(toJpeg)?.takeIf { it.isNotEmpty() }
        return if (jpeg != null && store(file, jpeg)) file else null
    }

    // Written beside the real name and moved into place, so a reader never
    // opens half a cover.
    private fun store(
        file: File,
        jpeg: ByteArray,
    ): Boolean {
        val partial = File(directory, "${file.name}.part")
        directory.mkdirs()
        val moved: Boolean =
            runCatching {
                partial.writeBytes(jpeg)
                file.delete()
                partial.renameTo(file)
            }.getOrDefault(false)
        if (moved) {
            file.setLastModified(clock())
            prune(keep = file)
        } else {
            partial.delete()
        }
        return moved
    }

    private fun prune(keep: File) {
        val covers: List<File> =
            directory
                .listFiles { candidate -> candidate.name.endsWith(".jpg") }
                .orEmpty()
                .sortedBy { it.lastModified() }
        covers
            .take((covers.size - maxFiles).coerceAtLeast(0))
            .filter { it != keep }
            .forEach { it.delete() }
    }

    private companion object {
        const val DEFAULT_MAX_FILES = 64
    }
}
