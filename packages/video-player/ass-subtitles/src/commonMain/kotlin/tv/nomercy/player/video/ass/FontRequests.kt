// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tv.nomercy.libass.FontManifest
import tv.nomercy.libass.FontSources
import tv.nomercy.libass.TtfNameParser
import tv.nomercy.player.core.ports.FetchResponse
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Font files at once, as on web. The video needs the rest of the connection. */
private const val FONT_DOWNLOADS = 2

private val signingFields = setOf("key", "sig", "signature", "token", "expires", "access_token")

/** The engine owns the bytes. Keep its first cache key but fetch with the latest signature after eviction. */
internal class FontRequests {
	private val first = mutableMapOf<String, String>()
	private val latest = mutableMapOf<String, String>()
	private val names = mutableMapOf<String, List<String>>()

	/** Shared by a load and the one that replaces it. */
	val downloads = Semaphore(FONT_DOWNLOADS)

	fun sources(fonts: FontSources): FontSources = fonts.copy(urls = fonts.urls.map(::cacheKey))

	fun request(key: String): String = latest[key] ?: key

	private fun cacheKey(url: String): String {
		if ('?' !in url) return url
		val fields = url.substringAfter('?').substringBefore('#').split('&')
		val stable = fields.filterNot { it.substringBefore('=').lowercase() in signingFields }
		if (stable.size == fields.size) return url
		val identity = url.substringBefore('?') + "?" + stable.joinToString("&")
		val key = first.getOrPut(identity) { url }
		latest[key] = url
		return key
	}

	fun manifest(
		url: String,
		bytes: ByteArray,
	): ByteArray {
		if ('?'.code.toByte() !in bytes) return bytes
		val root =
			try {
				Json.parseToJsonElement(bytes.decodeToString())
			} catch (_: SerializationException) {
				// Leave validation and the manifest warning to the engine's lenient parser.
				return bytes
			}
		return signedFiles(root, url).toString().encodeToByteArray()
	}

	private fun signedFiles(
		value: JsonElement,
		manifest: String,
	): JsonElement =
		when (value) {
			is JsonArray -> JsonArray(value.map { signedFiles(it, manifest) })
			is JsonObject -> JsonObject(value.mapValues { signedFiles(it.value, manifest) })
			is JsonPrimitive -> signedFile(value, manifest)
		}

	private fun signedFile(
		value: JsonPrimitive,
		manifest: String,
	): JsonPrimitive {
		if ('?' !in value.content) return value
		val file = FontManifest.parse(value.toString(), manifest).values.singleOrNull() ?: return value
		// The engine still has to resolve the original relative path against its manifest.
		return JsonPrimitive(value.content.substringBefore('?') + "?" + cacheKey(file).substringAfter('?'))
	}

	fun received(
		url: String,
		bytes: ByteArray,
	) {
		names[url] = TtfNameParser.extractFontNames(bytes, "")
	}

	fun missing(
		wanted: Set<String>,
		loaded: List<String>,
	): List<String> {
		if (wanted.isEmpty()) return emptyList()
		val byFile = names.entries.groupBy { fontFile(it.key) }
		val faces = loaded.flatMap { byFile[it] ?: return emptyList() }
		val available = faces.flatMap { it.value }.map { it.lowercase() }.toSet()
		return wanted.filterNot { it.lowercase() in available }
	}
}

private fun fontFile(url: String): String =
	url
		.substringBefore('?')
		.substringBefore('#')
		.substringAfterLast('/')
		.lowercase()

private val dialogueKey = "Dialogue:".encodeToByteArray()
private val lineEnds = setOf('\n'.code.toByte(), '\r'.code.toByte())

/** Stops at the first line, and never copies a large file into text. */
private fun ByteArray.holdDialogue(): Boolean =
	(0..size - dialogueKey.size).any { start ->
		val opensLine = start == 0 || this[start - 1] in lineEnds
		opensLine && dialogueKey.indices.all { this[start + it] == dialogueKey[it] }
	}

/** A superseded load and its replacement can both be suspended in the fetcher. */
internal class TrackFonts(
	private val requests: FontRequests,
	fonts: FontSources,
) : AbstractCoroutineContextElement(Key) {
	companion object Key : CoroutineContext.Key<TrackFonts>

	val sources = requests.sources(fonts)
	private var wanted = emptySet<String>()
	private val failed = mutableSetOf<String>()

	/** The engine opens a script whose dialogue is all damaged, and then shows nothing. */
	var hasDialogue = false
		private set

	suspend fun script(bytes: ByteArray) {
		hasDialogue = bytes.holdDialogue()
		if (sources.manifestUrl != null || sources.urls.isNotEmpty()) wanted = DialogueFonts().read(bytes)
	}

	fun request(url: String): String {
		if (url != sources.manifestUrl) failed.add(url)
		return requests.request(url)
	}

	suspend fun inTurn(download: suspend () -> FetchResponse): FetchResponse = requests.downloads.withPermit { download() }

	fun receive(
		url: String,
		bytes: ByteArray,
	): ByteArray {
		if (url == sources.manifestUrl) return requests.manifest(url, bytes)
		requests.received(url, bytes)
		if (bytes.isNotEmpty()) failed.remove(url)
		return bytes
	}

	fun shortfall(loaded: List<String>): Map<String, Any> =
		buildMap {
			val missing = requests.missing(wanted, loaded)
			if (missing.isNotEmpty()) put("families", missing)
			if (failed.isNotEmpty()) put("files", failed.map(::fontFile))
		}
}
