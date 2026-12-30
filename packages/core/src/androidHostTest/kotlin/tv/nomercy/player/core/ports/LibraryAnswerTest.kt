// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.media3.session.LibraryResult
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import tv.nomercy.player.core.errors.AuthError
import tv.nomercy.player.core.errors.CoreErrorCodes
import kotlin.test.assertEquals

/** A car that asks for the library gets an error result, and the cause is kept. */
@RunWith(RobolectricTestRunner::class)
class LibraryAnswerTest {
	// system-media/catalog-auth
	@Test
	fun theCarGetsAnExpiredSignInErrorWhenBrowsingRequiresNewCredentials() =
		runTest {
			val expired = AuthError(CoreErrorCodes.UNAUTHENTICATED, context = mapOf("httpStatus" to 401))
			var reported: Throwable? = null

			val answer: LibraryResult<String> = libraryAnswer({ reported = it }) { throw expired }

			assertEquals(expired, reported)
			assertEquals(LibraryResult.RESULT_ERROR_SESSION_AUTHENTICATION_EXPIRED, answer.resultCode)
		}

	@Test
	fun aTreeThatThrowsKeepsItsCause() =
		runTest {
			var heard: Throwable? = null
			val tree = IllegalStateException("no tree yet")

			val result: LibraryResult<String> = libraryAnswer({ heard = it }) { throw tree }

			assertEquals(LibraryResult.RESULT_ERROR_UNKNOWN to tree, result.resultCode to heard)
		}
}
