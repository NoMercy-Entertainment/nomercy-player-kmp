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
import kotlin.test.assertEquals

/** A car that asks for the library gets an error result, and the cause is kept. */
@RunWith(RobolectricTestRunner::class)
class LibraryAnswerTest {
	@Test
	fun aTreeThatThrowsKeepsItsCause() =
		runTest {
			var heard: Throwable? = null
			val tree = IllegalStateException("no tree yet")

			val result: LibraryResult<String> = libraryAnswer({ heard = it }) { throw tree }

			assertEquals(LibraryResult.RESULT_ERROR_UNKNOWN to tree, result.resultCode to heard)
		}
}
