// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import tv.nomercy.player.core.device.SoundOutputFacts
import tv.nomercy.player.core.device.SoundOutputType

public typealias AudioOutputKind = SoundOutputType

internal fun Platform.routerFor(engine: MediaBackend?): AudioOutputRouter? =
	if (this is EnginePlatform || this === UnconfiguredPlatform) engine?.outputRouter ?: audioOutput else audioOutput

/** A preference can take effect later. Only the engine can say where it plays. */
public data class AudioOutput(
	val id: String,
	val name: String,
	val kind: AudioOutputKind = AudioOutputKind.UNKNOWN,
	val isDefault: Boolean = false,
	val formats: SoundOutputFacts? = null,
	val isChosen: Boolean = false,
	val isInUse: Boolean = false,
)

public enum class AudioOutputResult {
	ACCEPTED,
	NOT_ALLOWED,
	GONE,
	FORMAT_UNSUPPORTED,
	NO_ENGINE,
}

public interface AudioOutputRouter {
	public suspend fun outputs(): List<AudioOutput>

	public suspend fun current(): AudioOutput?

	public suspend fun select(id: String): Boolean

	public suspend fun choose(id: String): AudioOutputResult =
		when {
			outputs().none { it.id == id } -> AudioOutputResult.GONE
			select(id) -> AudioOutputResult.ACCEPTED
			else -> AudioOutputResult.NOT_ALLOWED
		}

	public suspend fun selectAudioOutput(): AudioOutputResult = AudioOutputResult.NOT_ALLOWED

	public suspend fun useDefault(): AudioOutputResult =
		outputs().firstOrNull { it.isDefault }?.let { choose(it.id) } ?: AudioOutputResult.GONE

	public fun changes(): Flow<Unit> = emptyFlow()
}
