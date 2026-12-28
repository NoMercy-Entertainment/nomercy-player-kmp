// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.device.InstalledDecoders
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import java.io.File
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What an app hears when the real ExoPlayer cannot play a file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoFailureReasonTest {
	@get:Rule
	val folder = TemporaryFolder()

	private fun firstErrorOf(content: ByteArray): PlayerErrorEvent {
		InstalledDecoders.forget()
		val file: File = folder.newFile("film.mp4").apply { writeBytes(content) }
		val backend = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
		val errors: MutableList<PlayerErrorEvent> = mutableListOf()
		ComposedPlayer(backend = backend).on(CoreEvents.Error) { errors += it }
		CoroutineScope(Dispatchers.Default).launch { backend.load(file.toURI().toString(), LoadOptions()) }

		val started = TimeSource.Monotonic.markNow()
		while (errors.isEmpty() && started.elapsedNow() < 20.seconds) {
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
		}
		backend.release()
		shadowOf(Looper.getMainLooper()).idle()
		return errors.first()
	}

	@Test
	fun aFileWithoutAFilmInItIsNotOpened() {
		val error: PlayerErrorEvent = firstErrorOf("this is no film".encodeToByteArray())

		assertEquals(ReasonCode.CONTAINER_UNSUPPORTED, error.reason)
	}

	@Test
	fun aFilmWithoutADecoderSaysThatTheCodecIsMissing() {
		val film: ByteArray = checkNotNull(javaClass.getResourceAsStream("/playback/two-frames.mp4")).readBytes()

		val error: PlayerErrorEvent = firstErrorOf(film)
		assertEquals(CoreErrorCodes.CODEC_UNSUPPORTED to ReasonCode.VIDEO_CODEC_MISSING, error.code to error.reason)
	}
}
