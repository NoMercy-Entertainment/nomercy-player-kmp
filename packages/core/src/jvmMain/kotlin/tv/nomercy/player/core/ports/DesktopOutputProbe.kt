// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.nomercy.player.core.device.machineMpv
import tv.nomercy.player.core.device.queryMpv
import tv.nomercy.player.core.natives.libmpv.LibMpv
import tv.nomercy.player.core.natives.libmpv.property

/** A platform without a running engine can still populate the menu. */
internal class DesktopOutputProbe(
	private val library: () -> LibMpv? = ::machineMpv,
) : AudioOutputRouter {
	override suspend fun outputs(): List<AudioOutput> =
		withContext(Dispatchers.IO) {
			library()
				?.let { engine ->
					queryMpv(engine) { handle ->
						DesktopOutputs { name -> property(handle, name) }.snapshot()
					}
				}.orEmpty()
		}

	override suspend fun current(): AudioOutput? = null

	override suspend fun select(id: String): Boolean = choose(id) == AudioOutputResult.ACCEPTED

	override suspend fun choose(id: String): AudioOutputResult = AudioOutputResult.NO_ENGINE

	override suspend fun useDefault(): AudioOutputResult = AudioOutputResult.NO_ENGINE
}
