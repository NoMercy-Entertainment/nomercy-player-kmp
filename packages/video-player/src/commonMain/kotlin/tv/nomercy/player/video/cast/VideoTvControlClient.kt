// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import tv.nomercy.player.core.plugins.cast.RemoteQualityLevel

public interface VideoTvPresentation : tv.nomercy.player.core.plugins.cast.TvPresentation {
	public suspend fun setSubtitleTrack(trackId: String?)

	public suspend fun setQuality(level: RemoteQualityLevel)
}

public interface VideoTvControlClient :
	tv.nomercy.player.core.plugins.cast.TvTransport,
	tv.nomercy.player.core.plugins.cast.TvSession<RemoteEvent>,
	VideoTvPresentation

public open class KtorVideoTvControlClient(
	host: String,
	port: Int,
	http: HttpClient,
	token: suspend () -> String? = { null },
	json: Json = Json { ignoreUnknownKeys = true },
) : tv.nomercy.player.core.plugins.cast.TvConnection<RemoteEvent>(host, port, http, token, json),
	VideoTvControlClient {
	override fun event(frame: tv.nomercy.player.core.plugins.cast.RemoteEvent): RemoteEvent = frame.toReceiverEvent()

	override suspend fun setSubtitleTrack(trackId: String?) {
		val body = buildJsonObject { put("trackId", trackId?.let(::JsonPrimitive) ?: JsonNull) }
		sendPresentation("subtitle", body)
	}

	override suspend fun setQuality(level: RemoteQualityLevel) {
		sendPresentation("quality", buildJsonObject { put("level", level.name.lowercase()) })
	}
}
