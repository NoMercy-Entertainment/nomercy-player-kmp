// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.session.LibraryResult
import tv.nomercy.player.core.errors.AuthError
import tv.nomercy.player.core.errors.CoreErrorCodes
import kotlin.coroutines.cancellation.CancellationException

/** The answer of [block]; when it throws, an error result, and [onFailed] gets the cause. */
internal suspend fun <T : Any> libraryAnswer(
	onFailed: (Throwable) -> Unit,
	block: suspend () -> LibraryResult<T>,
): LibraryResult<T> =
	try {
		block()
	} catch (cancel: CancellationException) {
		throw cancel
	} catch (cause: AuthError) {
		onFailed(cause)
		val expired = cause.code == CoreErrorCodes.UNAUTHENTICATED
		LibraryResult.ofError(
			if (expired) LibraryResult.RESULT_ERROR_SESSION_AUTHENTICATION_EXPIRED else LibraryResult.RESULT_ERROR_UNKNOWN,
		)
	} catch (
		@Suppress("TooGenericExceptionCaught") cause: Throwable,
	) {
		// The tree is the app's own code, so anything it throws is a failed answer.
		onFailed(cause)
		LibraryResult.ofError(LibraryResult.RESULT_ERROR_UNKNOWN)
	}
