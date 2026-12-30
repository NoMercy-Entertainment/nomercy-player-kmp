// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError

public interface AudioInputRouter {
	public fun audioInputs(): Map<String, String>

	/** Null means the system only answers when capture starts. */
	public fun inputPermissionGranted(): Boolean?

	/** Cold mono PCM16 at 48 kHz. Cancel collection to release the input. */
	public fun captureAudio(id: String): Flow<ShortArray>
}

public fun Platform.audioInput(): AudioInputRouter? = this as? AudioInputRouter

public fun AudioInputRouter.captureAudio(selected: Flow<String?>): Flow<ShortArray> =
	channelFlow {
		selected.distinctUntilChanged().collectLatest { id ->
			if (id != null) captureAudio(id).collect { samples -> send(samples) }
		}
	}

internal const val INPUT_RATE = 48_000
internal const val INPUT_FRAMES = INPUT_RATE / 50

internal fun captureFailure(
	reason: String,
	cause: Exception? = null,
): PlayerError =
	PlayerError(
		code = CoreErrorCodes.LOAD_FAILED,
		scope = ErrorScope.backend("audio-input"),
		context = mapOf("reason" to reason),
		cause = cause,
	)
