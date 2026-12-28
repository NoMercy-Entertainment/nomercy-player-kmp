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

/** The failure of the player, with the answer of the server or the error code as our reason. */
internal fun appleFailure(error: AppleError): EngineFailure {
	val status: Int = error.httpStatus.takeIf { it in REFUSING_STATUSES } ?: 0
	val reason: ReasonCode = if (status == 0) reasonOfCode(error) else reasonOfStatus(status)
	return EngineFailure("${error.domain} ${error.code}", status, reason)
}

private fun reasonOfCode(error: AppleError): ReasonCode =
	when (error.domain) {
		AVFoundationErrorDomain -> AV_REASONS[error.code] ?: ReasonCode.UNEXPLAINED_ERROR
		NSURLErrorDomain ->
			if (error.code == NSURLErrorFileDoesNotExist) {
				ReasonCode.SOURCE_MISSING
			} else {
				ReasonCode.NETWORK_UNREACHABLE
			}
		else -> ReasonCode.UNEXPLAINED_ERROR
	}
