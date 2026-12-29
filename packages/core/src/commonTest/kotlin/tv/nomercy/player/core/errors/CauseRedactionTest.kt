// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.BackendErrorPayload
import tv.nomercy.player.core.events.CoreEvents
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val TOKEN = "madeUpToken123"

private const val SIGNED = "https://example.com/film.mp4?token=$TOKEN"

private class RequestFailed(
	message: String,
	cause: Throwable? = null,
) : Exception(message, cause)

private class TellsInItsName : Exception("the request failed") {
	override fun toString(): String = "TellsInItsName for $SIGNED"
}

/** An app logs the cause or sends it on. It must not sign anybody in there either. */
class CauseRedactionTest {
	private fun errorFrom(
		cause: Throwable? = null,
		context: Map<String, Any?> = emptyMap(),
	): PlayerError =
		PlayerError(CoreErrorCodes.LOAD_FAILED, ErrorScope.core(), cause = cause, context = context)

	// Everything a logger or a crash reporter reads from a throwable.
	private fun everythingOf(error: Throwable): String =
		generateSequence(error) { it.cause }
			.flatMap { listOf(it) + it.suppressedExceptions }
			.joinToString("\n") { "$it ${it.message}" } + "\n" + error.stackTraceToString()

	private fun assertHidden(cause: Throwable) {
		val told: String = everythingOf(errorFrom(cause))

		assertFalse(TOKEN in told, told)
	}

	@Test
	fun theAddressInTheMessageOfACauseIsHidden() {
		assertHidden(RequestFailed("no answer from $SIGNED"))
		assertHidden(RequestFailed("no answer from https://example.com/film.mp4#access_token=$TOKEN"))
		assertHidden(RequestFailed("no answer from https://$TOKEN@example.com/film.mp4"))
	}

	@Test
	fun theSignInHeaderInACauseIsHidden() {
		assertHidden(RequestFailed("refused, Authorization: Bearer $TOKEN"))
		assertHidden(RequestFailed("refused, Authorization=$TOKEN"))
		assertHidden(RequestFailed("refused, Cookie: lang=nl; session=$TOKEN"))
		assertHidden(RequestFailed("refused, {X-Api-Key=$TOKEN}"))
	}

	@Test
	fun aCauseUnderACauseAndOneBesideItAreHidden() {
		assertHidden(IllegalStateException("could not load", RequestFailed("no answer from $SIGNED")))
		assertHidden(IllegalStateException("could not load").apply { addSuppressed(RequestFailed(SIGNED)) })
		assertHidden(TellsInItsName())
	}

	@Test
	fun theCopySaysWhichTypeItWasAndWhere() {
		val told: String = everythingOf(errorFrom(RequestFailed("no answer from $SIGNED")))

		assertTrue("RequestFailed" in told, told)
		assertTrue("https://example.com/film.mp4?***" in told, told)
		assertTrue("CauseRedactionTest" in told, told)
	}

	@Test
	fun aCauseWithNothingToHideStaysItself() {
		val cause = RequestFailed("no answer from https://example.com/film.mp4")

		assertSame<Throwable?>(cause, errorFrom(cause).cause)
		assertNull(errorFrom().cause)
	}

	@Test
	fun aContextHoldsNoHeaderAndNoRawFailure() {
		val error =
			errorFrom(
				context =
					mapOf(
						"headers" to mapOf("Authorization" to TOKEN, "Cookie" to "session=$TOKEN"),
						"failure" to RequestFailed("no answer from $SIGNED"),
					),
			)

		val failure: Any? = error.context["failure"]
		assertFalse(TOKEN in "${error.context} ${(failure as Throwable).message}", error.context.toString())
	}

	@Test
	fun theEventOfAnEngineFailureIsCleaned() {
		val player = ComposedPlayer()
		val heard: MutableList<String> = mutableListOf()
		player.on(CoreEvents.BackendError) { heard += "${it.error}" }

		player.emit(CoreEvents.BackendError, BackendErrorPayload(error = "failed to open $SIGNED", kind = "video"))
		player.emit(CoreEvents.BackendError, BackendErrorPayload(error = RequestFailed(SIGNED), kind = "video"))

		assertFalse(heard.any { TOKEN in it }, heard.toString())
		assertTrue(heard.size == 2, heard.toString())
	}
}
