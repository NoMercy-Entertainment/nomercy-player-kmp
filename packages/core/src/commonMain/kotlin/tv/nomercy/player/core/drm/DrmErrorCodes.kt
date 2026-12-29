// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.drm

/** Why protected content would not play. */
public object DrmErrorCodes {
	/** This device cannot do the protection scheme. */
	public const val UNSUPPORTED_SCHEME: String = "core:drm/unsupported-scheme"

	/** A key could not be fetched. */
	public const val KEY_REQUEST_FAILED: String = "core:drm/key-request-failed"

	/** The license request failed. */
	public const val LICENSE_REQUEST_FAILED: String = "core:drm/license-request-failed"

	/** The license server said no. */
	public const val LICENSE_REFUSED: String = "core:drm/license-refused"

	/** The license server sent an empty license. */
	public const val LICENSE_EMPTY: String = "core:drm/license-empty"

	/** The screen or cable does not protect the picture enough. */
	public const val OUTPUT_NOT_PROTECTED: String = "core:drm/output-not-protected"

	/** The content is protected and there is no license address. */
	public const val LICENSE_URL_MISSING: String = "core:drm/license-url-missing"

	/** Every code of this object. */
	public val all: Set<String> =
		setOf(
			UNSUPPORTED_SCHEME,
			KEY_REQUEST_FAILED,
			LICENSE_REQUEST_FAILED,
			LICENSE_REFUSED,
			LICENSE_EMPTY,
			OUTPUT_NOT_PROTECTED,
			LICENSE_URL_MISSING,
		)
}
