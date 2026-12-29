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
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.nomercy.player.scenarios.Engine
import tv.nomercy.player.scenarios.Fact
import tv.nomercy.player.scenarios.Said
import kotlin.test.Test
import kotlin.test.assertEquals

/** The real mapping of ExoPlayer yields what the scripted engine of the scenarios says. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoSaysTest {
	private val spec = DataSpec(Uri.parse("https://media.example.com/stream.m3u8"))

	/** What the engine tells the player, after it spent the retries it has for [error]. */
	private fun toldAfter(error: PlaybackException): EngineFailure {
		val backend = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
		val told: MutableList<EngineFailure> = mutableListOf()
		backend.on(CanonicalBackendEvent.ERROR) { payload -> (payload as? EngineFailure)?.let(told::add) }
		shadowOf(Looper.getMainLooper()).idle()

		var attempts = 0
		while (told.isEmpty() && attempts <= SourceOutage.BACKOFF_MS.size) {
			backend.engineListener.onPlayerError(error)
			attempts++
		}
		backend.release()
		shadowOf(Looper.getMainLooper()).idle()
		return told.first()
	}

	private fun assertSays(
		fact: Fact,
		error: PlaybackException,
	) {
		val said: Said = Engine.EXO.says.getValue(fact)
		val failure: EngineFailure = toldAfter(error)

		assertEquals(
			listOf(said.word, said.status, said.reason, said.part),
			listOf(failure.code, failure.httpStatus, failure.reason, failure.part ?: failure.facts?.part),
		)
	}

	private fun refused(status: Int): PlaybackException =
		PlaybackException(
			"refused",
			HttpDataSource.InvalidResponseCodeException(status, null, null, emptyMap(), spec, ByteArray(0)),
			PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
		)

	private fun undecoded(
		renderer: String,
		mimeType: String,
	): PlaybackException =
		ExoPlaybackException.createForRenderer(
			IllegalStateException("output buffer was lost"),
			renderer,
			0,
			Format.Builder().setSampleMimeType(mimeType).build(),
			C.FORMAT_HANDLED,
			false,
			PlaybackException.ERROR_CODE_DECODING_FAILED,
		)

	@Test
	fun aRefusedPlaylist() {
		assertSays(Fact("playlist", status = 403), refused(403))
	}

	@Test
	fun aMissingPiece() {
		assertSays(Fact("piece", status = 404), refused(404))
	}

	@Test
	fun aPictureThatCannotBeDecoded() {
		assertSays(Fact("picture"), undecoded("MediaCodecVideoRenderer", MimeTypes.VIDEO_H264))
	}

	@Test
	fun aSoundThatCannotBeDecoded() {
		assertSays(Fact("sound"), undecoded("MediaCodecAudioRenderer", MimeTypes.AUDIO_AAC))
	}

	@Test
	fun aLineThatStaysDown() {
		val code: Int = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED

		assertSays(Fact("piece"), PlaybackException("no line", null, code))
	}
}
