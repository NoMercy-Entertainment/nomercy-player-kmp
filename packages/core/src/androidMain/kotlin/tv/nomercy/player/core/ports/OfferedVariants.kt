// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.SystemClock
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tv.nomercy.player.core.device.PlayableSource
import tv.nomercy.player.core.device.SourceVersion

/** The variants of one master playlist, by the `Format.id` that ExoPlayer gives them. */
internal data class VariantAddresses(
	val playlistUrl: String,
	val byFormatId: Map<String, String>,
)

/** Which variants of the url that plays belong to the offer of the item. Read on the playback thread as well. */
internal class OfferedVariants {
	private var addresses: VariantAddresses? = null
	private var frozen: String? = null
	private var retryAfter = 0L
	private var named: Map<String, PlayableSource> = emptyMap()

	/** What the url may play. Empty: the item has no offer. */
	@get:Synchronized
	var sources: List<PlayableSource> = emptyList()
		private set

	val hasOffer: Boolean get() = sources.isNotEmpty()

	/** Another url loads, so its playlist is not read yet. */
	@Synchronized
	fun newItem(sources: List<PlayableSource>) {
		addresses = null
		frozen = null
		choose(sources)
	}

	/** Other sources of the url that is loaded already. */
	@Synchronized
	fun choose(sources: List<PlayableSource>) {
		this.sources = sources
		nameVariants()
	}

	@Synchronized
	fun listed(addresses: VariantAddresses) {
		this.addresses = addresses
		nameVariants()
	}

	/** Null without an offer, for a refused variant, and when nothing tells which of several versions this is. */
	@Synchronized
	fun sourceOf(formatId: String?): PlayableSource? = if (named.isEmpty()) sources.singleOrNull() else named[formatId]

	/** Never true when no variant is named: then the playlist is not the one of the offer. */
	@Synchronized
	fun isRefused(formatId: String?): Boolean {
		if (named.isNotEmpty() && formatId !in named) return true
		val unavailable = frozen ?: return false
		return SystemClock.elapsedRealtime() < retryAfter && addresses?.byFormatId?.get(formatId) == unavailable
	}

	// A reconnect creates a new track selection and loses Media3's exclusion of the stuck playlist.
	@Synchronized
	fun excludeFrozen(url: String) {
		val variants = addresses?.byFormatId ?: return
		val alternative = variants.any { (id, address) -> address != url && (named.isEmpty() || id in named) }
		if (alternative && url in variants.values) {
			frozen = url
			retryAfter = SystemClock.elapsedRealtime() + DefaultLoadErrorHandlingPolicy.DEFAULT_TRACK_EXCLUSION_MS
		}
	}

	private fun nameVariants() {
		val versions: List<SourceVersion> = sources.filterIsInstance<SourceVersion>()
		val playlist: HttpUrl? = addresses?.playlistUrl?.toHttpUrlOrNull()
		named =
			addresses
				?.byFormatId
				.orEmpty()
				.mapNotNull { (formatId, address) ->
					versions.firstOrNull { version -> playlist.isSame(address, version.variantUri) }?.let { formatId to it }
				}.toMap()
	}
}

/** A login token can sit in the query of a variant, so only what [wanted] names has to match. */
private fun HttpUrl?.isSame(
	address: String,
	wanted: String?,
): Boolean {
	val variant: HttpUrl = this?.resolve(address) ?: return false
	val version: HttpUrl = wanted?.let(::resolve) ?: return false
	return variant.encodedPath == version.encodedPath &&
		version.queryParameterNames.all { name -> variant.queryParameter(name) == version.queryParameter(name) }
}
