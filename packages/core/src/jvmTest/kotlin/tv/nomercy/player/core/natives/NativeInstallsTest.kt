// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.natives

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NativeInstallsTest {
	private var tried = 0
	private val directory = File("payload")

	@Test
	fun aFailedDownloadIsTriedAgainAtTheNextQuestion() {
		val installs =
			NativeInstalls {
				if (++tried == 1) NativeInstall.absent("no network") else NativeInstall.at(directory)
			}

		assertNull(installs.of(NativeRuntimeKind.LIB_MPV).directory)
		assertEquals(directory, installs.of(NativeRuntimeKind.LIB_MPV).directory)
	}

	@Test
	fun anInstalledPayloadIsNotInstalledAgain() {
		val installs = NativeInstalls { NativeInstall.at(directory).also { tried++ } }

		repeat(3) { installs.of(NativeRuntimeKind.LIB_MPV) }

		assertEquals(1, tried)
	}
}
