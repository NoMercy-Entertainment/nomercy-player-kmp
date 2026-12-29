// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import platform.AVFoundation.AVErrorApplicationIsNotAuthorized
import platform.AVFoundation.AVErrorContentIsNotAuthorized
import platform.AVFoundation.AVErrorContentIsProtected
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVErrorDecoderNotFound
import platform.AVFoundation.AVErrorDecoderTemporarilyUnavailable
import platform.AVFoundation.AVErrorFileFormatNotRecognized
import platform.AVFoundation.AVErrorFormatUnsupported
import platform.AVFoundation.AVErrorMediaServicesWereReset
import platform.AVFoundation.AVFoundationErrorDomain
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorFileDoesNotExist
import platform.Foundation.NSURLErrorHTTPTooManyRedirects
import platform.Foundation.NSURLErrorNoPermissionsToReadFile
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.ErrorFacts
import tv.nomercy.player.core.errors.PlatformAnswer
import tv.nomercy.player.core.errors.partOf
import tv.nomercy.player.core.errors.redacted
import tv.nomercy.player.core.ports.EngineFailure

private val AV_REASONS: Map<Long, ReasonCode> =
	mapOf(
		AVErrorDecodeFailed to ReasonCode.MEASURED_DECODE_ERROR,
		AVErrorDecoderNotFound to ReasonCode.VIDEO_CODEC_MISSING,
		AVErrorDecoderTemporarilyUnavailable to ReasonCode.DECODERS_IN_USE,
		AVErrorFormatUnsupported to ReasonCode.VIDEO_COMBINATION_UNSUPPORTED,
		AVErrorFileFormatNotRecognized to ReasonCode.CONTAINER_UNSUPPORTED,
		AVErrorContentIsProtected to ReasonCode.SOURCE_PROTECTED,
		AVErrorContentIsNotAuthorized to ReasonCode.SOURCE_PROTECTED,
		AVErrorApplicationIsNotAuthorized to ReasonCode.SOURCE_PROTECTED,
		AVErrorMediaServicesWereReset to ReasonCode.ENGINE_FAILED,
	)

private val REFUSING_STATUSES: IntRange = 400..599
private const val FORBIDDEN_STATUS = 403

/** AVFoundation says these when it takes a format on, so no damage in the middle of a file causes them. */
private val REFUSED_AT_START_CODES: Set<Long> = setOf(AVErrorDecoderNotFound, AVErrorFormatUnsupported)

/** The failure of the player, with the answer of the server or the error code as our reason. */
internal fun appleFailure(error: AppleError): EngineFailure {
	val status: Int = error.httpStatus.takeIf { it in REFUSING_STATUSES } ?: 0
	val reason: ReasonCode = if (status == 0) reasonOfCode(error) else reasonOfStatus(status)
	val failure: EngineFailure = failureOf("${error.domain} ${error.code}", status, reason, error)
	val isOfTheDecoder: Boolean = status == 0 && error.domain == AVFoundationErrorDomain
	failure.isFromStart = isOfTheDecoder && error.code in REFUSED_AT_START_CODES
	val isRefused: Boolean = error.domain == NSURLErrorDomain && error.code == NSURLErrorNoPermissionsToReadFile
	failure.isFinal = status == FORBIDDEN_STATUS || (status == 0 && isRefused)
	return failure
}

/** The screen has no HDR and nothing converts the picture, so it is not shown. */
internal fun hdrFailure(): EngineFailure = failureOf(CoreErrorCodes.HDR_UNPLAYABLE, 0, ReasonCode.SCREEN_NO_HDR, null)

/** The address of the source does not read as one. It is not kept: it may sign somebody in. */
internal fun addressFailure(): EngineFailure = failureOf("address not readable", 0, ReasonCode.SOURCE_MISSING, null)

private fun failureOf(
	word: String,
	status: Int,
	reason: ReasonCode,
	error: AppleError?,
): EngineFailure {
	val failure = EngineFailure(word, status, reason)
	failure.facts =
		ErrorFacts(
			part = partOf(reason, error?.isAboutSound() == true),
			platform = PlatformAnswer(code = word, text = error?.let(::textOf), httpStatus = status.takeIf { it != 0 }),
		)
	return failure
}

private fun AppleError.isAboutSound(): Boolean {
	if (audioOnly) return true
	val audioDomain = underlying.orEmpty().startsWith("AudioToolbox")
	return audioDomain || text.orEmpty().contains("audio decoder", ignoreCase = true)
}

private fun textOf(error: AppleError): String? {
	val under: String? = error.underlying?.let { "($it)" }
	val words: String = listOfNotNull(error.text, under).joinToString(" ")
	return redacted(words).ifEmpty { null }
}

private fun reasonOfCode(error: AppleError): ReasonCode =
	when (error.domain) {
		AVFoundationErrorDomain -> AV_REASONS[error.code] ?: ReasonCode.UNEXPLAINED_ERROR
		NSURLErrorDomain -> reasonOfUrlError(error.code)
		else -> ReasonCode.UNEXPLAINED_ERROR
	}

private fun reasonOfUrlError(code: Long): ReasonCode =
	when (code) {
		NSURLErrorFileDoesNotExist -> ReasonCode.SOURCE_MISSING
		NSURLErrorHTTPTooManyRedirects -> ReasonCode.SERVER_ERROR
		// What AVFoundation says for an HTTP 403.
		NSURLErrorNoPermissionsToReadFile -> ReasonCode.ACCESS_DENIED
		else -> ReasonCode.NETWORK_UNREACHABLE
	}
