// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVErrorMediaTypeKey
import platform.AVFoundation.AVErrorUnknown
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.currentItem
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSRunLoop
import platform.Foundation.NSURLErrorAppTransportSecurityRequiresSecureConnection
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorServerCertificateUntrusted
import platform.Foundation.NSUnderlyingErrorKey
import platform.Foundation.dateByAddingTimeInterval
import platform.Foundation.runUntilDate
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.errors.facts
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val LIMIT = 20
private const val SILENT_SECONDS = 3
private const val TURN = 0.05
private const val WAITING = "waiting"

private class LocalFilm(
	name: String,
) : PlaylistItem {
	override val id = defaultIdGenerator().next()
	override val url = "$SERVER/$name?$id"
	override val title: String? = null
}

@OptIn(ExperimentalForeignApi::class)
class AppleRequestTest {
	private val backend = AVPlayerVideoBackend()
	private val player = ComposedPlayer(backend = backend, video = backend)
	private val failures = MutableStateFlow(emptyList<PlayerErrorEvent>())
	private val errors get() = failures.value
	private val started = TimeSource.Monotonic.markNow()
	private val left: Duration get() = LIMIT.seconds - started.elapsedNow()

	@Test
	fun anUntrustedCertificateEndsWithTheServerReason() =
		refusal(NSURLErrorServerCertificateUntrusted, ReasonCode.SERVER_ERROR)

	@Test
	fun blockedPlainHttpEndsWithAccessDenied() =
		refusal(NSURLErrorAppTransportSecurityRequiresSecureConnection, ReasonCode.ACCESS_DENIED)

	@Test
	fun aMissingHostEndsWithTheHostError() = refusal(NSURLErrorCannotFindHost, ReasonCode.NETWORK_UNREACHABLE)

	// Deliver the system's nested error on a real item without depending on DNS or the host app's ATS policy.
	private fun refusal(
		code: Long,
		reason: ReasonCode,
	) = withFilm("vod.m3u8") {
		until { backend.avPlayer.currentItem != null }
		val cause = NSError(NSURLErrorDomain, code, null)
		postFailure(AVErrorUnknown, mapOf(NSUnderlyingErrorKey to cause))
		until { errors.isNotEmpty() }
		assertEquals(reason, errors.single().reason)
		assertEquals(
			"$NSURLErrorDomain $code",
			errors
				.single()
				.facts
				?.platform
				?.code,
		)
		assertEquals(null, backend.avPlayer.currentItem)
	}

	@Test
	fun aFailedLivePictureWarnsAfterPlaybackResumes() {
		val warnings = MutableStateFlow(emptyList<PlayerErrorEvent>())
		player.on(CoreEvents.Warning) { event -> warnings.update { it + event } }
		withFilm("open.m3u8") {
			until { backend.isLive() && backend.currentTime() > 0.0 }
			val position = backend.currentTime()
			postFailure(AVErrorDecodeFailed, mapOf(AVErrorMediaTypeKey to AVMediaTypeVideo))
			until { warnings.value.isNotEmpty() && backend.currentTime() > position }
			val warning = warnings.value.single()
			assertEquals("core:media/decode-skip", warning.code)
			assertEquals(Part.VIDEO_DECODER.id, warning.context["part"])
			assertTrue(errors.isEmpty())
		}
	}

	private fun postFailure(
		code: Long,
		details: Map<Any?, *>,
	) {
		val wrapped = NSError(AVFoundationErrorDomain, code, details)
		NSNotificationCenter.defaultCenter.postNotificationName(
			AVPlayerItemFailedToPlayToEndTimeNotification,
			checkNotNull(backend.avPlayer.currentItem),
			mapOf<Any?, Any?>(AVPlayerItemFailedToPlayToEndTimeErrorKey to wrapped),
		)
	}

	@Test
	fun aFinishedEmptyPlaylistIsRequestedOnce() =
		withFilm("empty.m3u8") { film ->
			until { errors.isNotEmpty() }
			assertEquals("core:media/empty-playlist", errors.single().code)
			assertEquals(1, count(film, left))
		}

	@Test
	fun aMissingMiddlePieceIsSkippedOrNamedMissing() {
		val skipped = MutableStateFlow(false)
		player.on(CoreEvents.Warning) { if (it.reason == ReasonCode.SOURCE_MISSING) skipped.value = true }
		withFilm("missing.m3u8") {
			until { errors.isNotEmpty() || (skipped.value && backend.currentTime() > 6.0) }
			if (errors.isNotEmpty()) assertEquals(ReasonCode.SOURCE_MISSING, errors.single().reason)
		}
	}

	private fun withFilm(
		name: String,
		check: (LocalFilm) -> Unit,
	) {
		val film = LocalFilm(name)
		val options = PlayerConfig()
		options.recoveryLimits.noLineSeconds = LIMIT
		options.recoveryLimits.silentPieceSeconds = LIMIT
		player.on(CoreEvents.Error) { event -> failures.update { it + event } }
		try {
			AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null)
			AVAudioSession.sharedInstance().setActive(true, null)
			runBlocking {
				withTimeout(left) {
					player.setup(options)
					backend.mute()
					player.load(film)
					if (errors.isEmpty()) player.play()
				}
			}
			check(film)
		} finally {
			runBlocking { player.dispose() }
		}
	}

	private fun until(done: () -> Boolean) {
		while (left.isPositive() && !done()) {
			val turn = minOf(TURN, left.toDouble(kotlin.time.DurationUnit.SECONDS))
			NSRunLoop.currentRunLoop.runUntilDate(NSDate().dateByAddingTimeInterval(turn))
		}
		assertTrue(done(), "deadline reached, errors=$errors")
	}
}

private fun count(
	film: LocalFilm,
	remaining: Duration,
): Int =
	runBlocking {
		withTimeout(remaining) { checkNotNull(readApplePlaylist("$SERVER/count?${film.id}", emptyMap())).toInt() }
	}

@OptIn(ExperimentalCoroutinesApi::class)
class AppleSilentRequestTest {
	@Test
	fun anAcceptedSilentRequestReportsWaitingThenStops() =
		runTest(timeout = SILENT_SECONDS.seconds) {
			val backend = AVPlayerVideoBackend()
			val player = ComposedPlayer(backend = backend, video = backend, scope = backgroundScope)
			val film = LocalFilm("silent.mp4")
			val options = PlayerConfig()
			options.recoveryLimits.silentPieceSeconds = SILENT_SECONDS
			options.recoveryLimits.noLineSeconds = LIMIT
			val events = mutableListOf<String>()
			player.on(CoreEvents.BackendWaiting) { events += WAITING }
			player.on(CoreEvents.Error) { events += it.code }
			try {
				player.setup(options)
				player.load(film)
				player.play()
				runCurrent()
				assertTrue(count(film, SILENT_SECONDS.seconds) > 0, "server never received the request")
				assertEquals(listOf(WAITING), events)
				advanceTimeBy(SILENT_SECONDS.seconds.inWholeMilliseconds)
				assertEquals(listOf(WAITING), events)
				runCurrent()
				assertEquals(listOf(WAITING, "core:network/stalled"), events)
			} finally {
				player.dispose()
			}
		}
}
