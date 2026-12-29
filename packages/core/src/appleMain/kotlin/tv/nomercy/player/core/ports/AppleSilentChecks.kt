// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.AVFoundation.AVErrorUnknown
import platform.AVFoundation.AVFoundationErrorDomain
import platform.Foundation.NSURL
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.appleFailure
import tv.nomercy.player.core.device.isProtectedMp4

private const val PLAYLIST_BYTES_MOST = 65_536

internal suspend fun readApplePlaylist(
	address: String,
	headers: Map<String, String>,
): String? =
	NSURL.URLWithString(address)?.let { appleSourceBytes(it, headers, 0L, PLAYLIST_BYTES_MOST) }?.decodeToString()

/** Reads the source itself where AVFoundation says too little about it. */
internal class AppleSilentChecks(
	private val failed: (EngineFailure) -> Unit,
	private val growing: () -> Unit,
) {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
	private var checks = SupervisorJob()
	private var url: NSURL? = null
	private var headers: Map<String, String> = emptyMap()
	private var isAsked = false

	suspend fun newSource(
		url: NSURL,
		options: LoadOptions,
		read: suspend (String, Map<String, String>) -> String?,
	): Boolean {
		checks.cancel()
		checks = SupervisorJob()
		this.url = url
		headers = options.headers
		isAsked = false
		val address = url.absoluteString?.takeIf { isPlaylist(url) } ?: return true
		val mine = checks
		return !playlistIsEmpty(address) { at ->
			val text = read(at, options.headersAt(at))
			if (text != null && mine.isActive) noteOpenPlaylist(text)
			text
		}
	}

	private fun noteOpenPlaylist(text: String) {
		// A partial read can leave a finished playlist's end mark out.
		if (text.encodeToByteArray().size < PLAYLIST_BYTES_MOST && isGrowingPlaylist(text)) growing()
	}

	/** Reports [error], after a look into the file when the error does not say what is wrong with it. */
	fun failed(error: AppleError) {
		val isUnsaid: Boolean = error.domain == AVFoundationErrorDomain && error.code == AVErrorUnknown
		val address: NSURL? = url?.takeIf { isUnsaid && !isPlaylist(it) }
		if (address == null) {
			failed.invoke(appleFailure(error))
			return
		}
		if (isAsked) return
		isAsked = true
		val asked: Map<String, String> = headers
		scope.launch(checks) {
			val isProtected: Boolean =
				isProtectedMp4 { from, length -> appleSourceBytes(address, asked, from, length) }
			failed.invoke(if (isProtected) protectedFileFailure() else appleFailure(error))
		}
	}

	fun release() {
		checks.cancel()
		scope.cancel()
	}

	private fun isPlaylist(address: NSURL): Boolean = address.path?.endsWith(".m3u8", ignoreCase = true) == true
}
