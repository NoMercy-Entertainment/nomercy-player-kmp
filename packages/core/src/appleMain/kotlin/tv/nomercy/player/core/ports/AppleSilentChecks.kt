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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFoundation.AVErrorUnknown
import platform.AVFoundation.AVFoundationErrorDomain
import platform.Foundation.NSURL
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.appleFailure
import tv.nomercy.player.core.device.isProtectedMp4

// An empty playlist keeps an item loading with no error for as long as it is left.
private const val SILENT_PLAYLIST_MILLIS = 5_000L
private const val PLAYLIST_BYTES_MOST = 65_536

/** Reads the source itself where AVFoundation says too little about it. */
internal class AppleSilentChecks(
	private val isOpened: () -> Boolean,
	private val stop: () -> Unit,
	private val failed: (EngineFailure) -> Unit,
) {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
	private var checks = SupervisorJob()
	private var url: NSURL? = null
	private var headers: Map<String, String> = emptyMap()
	private var isAsked = false

	fun newSource(
		url: NSURL,
		headers: Map<String, String>,
	) {
		checks.cancel()
		checks = SupervisorJob()
		this.url = url
		this.headers = headers
		isAsked = false
		if (isPlaylist(url)) watchPlaylist(url, checks)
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

	private fun watchPlaylist(
		address: NSURL,
		job: Job,
	) {
		val text: String = address.absoluteString ?: return
		val asked: Map<String, String> = headers
		scope.launch(job) {
			delay(SILENT_PLAYLIST_MILLIS)
			if (!isOpened()) endIfEmpty(text, asked)
		}
	}

	private suspend fun endIfEmpty(
		text: String,
		asked: Map<String, String>,
	) {
		val isEmpty: Boolean =
			playlistIsEmpty(text) { at ->
				NSURL.URLWithString(at)?.let { appleSourceBytes(it, asked, 0L, PLAYLIST_BYTES_MOST) }?.decodeToString()
			}
		if (isEmpty && !isOpened()) {
			stop()
			failed.invoke(emptyPlaylistFailure())
		}
	}

	private fun isPlaylist(address: NSURL): Boolean = address.path?.endsWith(".m3u8", ignoreCase = true) == true
}
