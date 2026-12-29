// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

@Deprecated("Use player.errorText(event) to include the playback reason and the player's language.")
public object PlaybackErrorMessage {
	@Deprecated("Use player.errorText(event) or errorText(code) when only the code is available.")
	public fun forError(
		code: String?,
		message: String?,
	): String = ChromeError(code, message).readable
}
