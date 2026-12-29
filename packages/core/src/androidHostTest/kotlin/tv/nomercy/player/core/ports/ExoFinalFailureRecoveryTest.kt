// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.EOFException
import java.net.ProtocolException
import kotlin.test.Test
import kotlin.test.assertEquals

/** What asking again cannot mend is told at once, and a spent outage ladder is the end. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoFinalFailureRecoveryTest {
	private val spec = DataSpec(Uri.parse("https://example.invalid/clip.mp4"))

	/** For every error of [error] the engine gets: null when it rides it out, else whether it is final. */
	private fun toldAfter(
		error: PlaybackException,
		times: Int = 1,
	): List<Boolean> {
		val backend = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
		val told: MutableList<Boolean> = mutableListOf()
		backend.on(CanonicalBackendEvent.ERROR) { failure -> told += (failure as EngineFailure).isFinal }
		shadowOf(Looper.getMainLooper()).idle()

		repeat(times) { backend.engineListener.onPlayerError(error) }
		backend.release()
		shadowOf(Looper.getMainLooper()).idle()
		return told
	}

	@Test
	fun a403IsToldAtOnce() {
		val refused =
			HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), spec, ByteArray(0))

		val error = PlaybackException("test", refused, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)

		assertEquals(listOf(true), toldAfter(error))
	}

	@Test
	fun aRedirectLoopIsToldAtOnce() {
		val code: Int = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
		val loop =
			HttpDataSource.HttpDataSourceException(
				ProtocolException("Too many follow-up requests: 21"),
				spec,
				code,
				HttpDataSource.HttpDataSourceException.TYPE_OPEN,
			)

		assertEquals(listOf(true), toldAfter(PlaybackException("test", loop, code)))
	}

	@Test
	fun aFileThatIsCutShortIsToldAtOnce() {
		val error = PlaybackException("test", EOFException(), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

		assertEquals(listOf(true), toldAfter(error))
	}

	@Test
	fun aLineThatClosesEarlyIsStillRiddenOut() {
		val code: Int = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
		val dropped =
			HttpDataSource.HttpDataSourceException(
				EOFException(),
				spec,
				code,
				HttpDataSource.HttpDataSourceException.TYPE_READ,
			)

		assertEquals(emptyList(), toldAfter(PlaybackException("test", dropped, code)))
	}

	@Test
	fun aSpentLadderIsFinal() {
		val error = PlaybackException("test", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)

		assertEquals(listOf(true), toldAfter(error, times = SourceOutage.BACKOFF_MS.size + 1))
	}
}
