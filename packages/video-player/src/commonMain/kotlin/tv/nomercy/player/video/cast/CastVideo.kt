// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.plugins.cast.CastWaker
import tv.nomercy.player.core.plugins.cast.defaultCastWaker
import tv.nomercy.player.core.plugins.cast.DEFAULT_TV_PORT as SHARED_TV_PORT
import tv.nomercy.player.core.plugins.cast.defaultCastHttpClient as sharedCastHttpClient

public fun videoCastPlugin(
	host: String,
	scope: CoroutineScope,
	port: Int = SHARED_TV_PORT,
	token: suspend () -> String? = { null },
	http: HttpClient = sharedCastHttpClient(),
	waker: CastWaker = defaultCastWaker(),
): VideoCastPlugin {
	val client = KtorVideoTvControlClient(host = host, port = port, http = http, token = token)

	return VideoCastPlugin(RemoteVideoController(client, scope), scope, waker)
}

@Deprecated("Use tv.nomercy.player.core.plugins.cast.defaultCastHttpClient")
public fun defaultCastHttpClient(): HttpClient = sharedCastHttpClient()

@Deprecated("Use tv.nomercy.player.core.plugins.cast.DEFAULT_TV_PORT")
public const val DEFAULT_TV_PORT: Int = SHARED_TV_PORT
