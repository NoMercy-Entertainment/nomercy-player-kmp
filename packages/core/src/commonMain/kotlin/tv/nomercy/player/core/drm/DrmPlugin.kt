// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.drm

import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import tv.nomercy.player.core.errors.stateError
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.ports.FetchOptions

// Playing content that is protected.
//
// It carries the configuration and it degrades. An engine that cannot run the
// scheme says so through an event rather than a throw, because a device that
// cannot decrypt one version of a film can very often play another, and a chrome
// that was handed an exception has nothing left to offer. A viewer should see
// "this version will not play here", not a crash.
//
// The licence exchanges themselves are not here yet and the plan says why: the
// server has key storage and encoder building blocks but no client key route and
// no licence endpoint. Building a request against a URL nobody serves would look
// finished and work never.
public open class DrmPlugin(
	private val config: DrmConfig,
	private val capability: DrmCapability = ClearOnly,
) : Plugin<DrmConfig>() {
	public companion object Manifest : PluginManifest {
		override val id: String = "drm"

		// Two, matching the web plugin this mirrors.
		override val version: String = "2.0.0"
	}

	override val manifest: PluginManifest get() = Manifest

	override val options: DrmConfig get() = config

	// Answered from the engine at install time rather than at the first key,
	// so a chrome can choose a different version before anything has played
	// rather than after a viewer has watched a spinner.
	public open val isPlayable: Boolean get() = capability.supports(config.scheme)

	/**
	 * Fetch a licence blob from the configured licence server.
	 *
	 * The transforms run around the exchange, as they do on the reference, so a
	 * caller can apply HMAC or a proprietary signing scheme without
	 * subclassing — which is the whole reason they are configuration rather
	 * than overridable methods. DrmConfig has carried both since it was
	 * written and nothing ever called them, because this method did not exist:
	 * a host doing its own licence exchange had to bypass the plugin entirely.
	 *
	 * POST with the challenge as the body, because that is what a licence
	 * server expects.
	 */
	public open suspend fun fetchLicense(challenge: ByteArray): ByteArray {
		val url: String =
			config.licenseUrl ?: throw stateError(
				DrmErrorCodes.LICENSE_URL_MISSING,
				"DrmPlugin: licenseUrl is required.",
			)

		val request: ByteArray = config.transformLicenseRequest?.invoke(challenge) ?: challenge

		val exchange = DrmLicenseExchange(request)
		val signed = config.customSignRequest?.invoke(exchange) ?: exchange
		val fetched =
			coroutineScope {
				val stop = attachedHost?.on(CoreEvents.Stop) { cancel() }
				val disposed = attachedHost?.on(CoreEvents.Dispose) { cancel() }
				try {
					fetch(url, FetchOptions(method = "POST", headers = signed.headers, bodyBytes = signed.body))
				} finally {
					stop?.dispose()
					disposed?.dispose()
				}
			}
		val response: ByteArray =
			fetched.bytes ?: throw stateError(
				DrmErrorCodes.LICENSE_REQUEST_FAILED,
				"DrmPlugin: the licence response carried no bytes (status ${fetched.status}).",
				mapOf("status" to fetched.status),
			)

		response.requireLicense()
		return config.transformLicenseResponse?.invoke(response)?.requireLicense() ?: response
	}

	private fun ByteArray.requireLicense(): ByteArray {
		if (isEmpty()) throw stateError(DrmErrorCodes.LICENSE_EMPTY, "The license server returned an empty license.")
		return this
	}

	override fun use() {
		if (!isPlayable) {
			report(
				DrmErrorCodes.UNSUPPORTED_SCHEME,
				"this device cannot play ${config.scheme} content",
			)
			emit(DrmEvents.Unsupported, DrmUnsupported(config.scheme, DrmErrorCodes.UNSUPPORTED_SCHEME))
		}
	}
}
