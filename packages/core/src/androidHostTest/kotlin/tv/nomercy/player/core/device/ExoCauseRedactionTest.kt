// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorScope
import tv.nomercy.player.core.errors.PlayerError
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val TOKEN = "madeUpToken123"

/** Media3 keeps the whole request on its failure, with the signed address and the sign-in header. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoCauseRedactionTest {
	private val request: DataSpec =
		DataSpec
			.Builder()
			.setUri(Uri.parse("https://example.com/film.mp4?token=$TOKEN"))
			.setHttpRequestHeaders(mapOf("Authorization" to "Bearer $TOKEN"))
			.build()

	private val refused =
		HttpDataSource.InvalidResponseCodeException(403, null, null, emptyMap(), request, ByteArray(0))

	@Test
	fun theRequestDoesNotLeaveWithTheError() {
		val error =
			PlayerError(
				CoreErrorCodes.LOAD_FAILED,
				ErrorScope.core(),
				cause = PlaybackException("test", refused, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS),
			)
		val chain: List<Throwable> = generateSequence<Throwable>(error.cause) { it.cause }.toList()

		assertFalse(chain.any { it is HttpDataSource.HttpDataSourceException }, chain.toString())
		assertFalse(TOKEN in error.stackTraceToString())
		assertTrue("InvalidResponseCodeException" in error.stackTraceToString(), error.stackTraceToString())
	}
}
