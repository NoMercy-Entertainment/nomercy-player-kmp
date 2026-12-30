// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import tv.nomercy.player.core.plugins.cast.decodeRemoteEvent as decodeFrame

@Deprecated("Use tv.nomercy.player.core.plugins.cast.CastWaker")
public typealias CastWaker = tv.nomercy.player.core.plugins.cast.CastWaker

@Deprecated("Use tv.nomercy.player.core.plugins.cast.DeviceDiscovery")
public typealias DeviceDiscovery = tv.nomercy.player.core.plugins.cast.DeviceDiscovery

@Deprecated("Use tv.nomercy.player.core.plugins.cast.NoDeviceDiscovery")
public typealias NoDeviceDiscovery = tv.nomercy.player.core.plugins.cast.NoDeviceDiscovery

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemoteDevice")
public typealias RemoteDevice = tv.nomercy.player.core.plugins.cast.RemoteDevice

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemoteItemKind")
public typealias RemoteItemKind = tv.nomercy.player.core.plugins.cast.RemoteItemKind

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemotePlaybackState")
public typealias RemotePlaybackState = tv.nomercy.player.core.plugins.cast.RemotePlaybackState

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemotePlayerState")
public typealias RemotePlayerState = tv.nomercy.player.core.plugins.cast.RemotePlayerState

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemotePlaylist")
public typealias RemotePlaylist = tv.nomercy.player.core.plugins.cast.RemotePlaylist

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemotePlaylistItem")
public typealias RemotePlaylistItem = tv.nomercy.player.core.plugins.cast.RemotePlaylistItem

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemoteQualityLevel")
public typealias RemoteQualityLevel = tv.nomercy.player.core.plugins.cast.RemoteQualityLevel

@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemoteServer")
public typealias RemoteServer = tv.nomercy.player.core.plugins.cast.RemoteServer

@Deprecated("Use tv.nomercy.player.core.plugins.cast.SseAccumulator")
public typealias SseAccumulator = tv.nomercy.player.core.plugins.cast.SseAccumulator

@Deprecated("Use tv.nomercy.player.core.plugins.cast.TvSession")
public typealias TvSession = tv.nomercy.player.core.plugins.cast.TvSession<RemoteEvent>

@Deprecated("Use tv.nomercy.player.core.plugins.cast.TvTransport")
public typealias TvTransport = tv.nomercy.player.core.plugins.cast.TvTransport

@Deprecated("Use tv.nomercy.player.core.plugins.cast.UnsupportedCastWaker")
public typealias UnsupportedCastWaker = tv.nomercy.player.core.plugins.cast.UnsupportedCastWaker

@Deprecated("Use tv.nomercy.player.core.plugins.cast.WakeOutcome")
public typealias WakeOutcome = tv.nomercy.player.core.plugins.cast.WakeOutcome

@Deprecated("Use tv.nomercy.player.core.plugins.cast.CAST_SOURCE")
public const val CAST_SOURCE: String = tv.nomercy.player.core.plugins.cast.CAST_SOURCE

@Deprecated("Use tv.nomercy.player.core.plugins.cast.decodeRemoteEvent")
public fun decodeRemoteEvent(
	name: String,
	payload: String,
	json: kotlinx.serialization.json.Json,
): RemoteEvent? = decodeFrame(name, payload, json)?.toReceiverEvent()

@Deprecated("Use VideoTvControlClient")
public typealias TvControlClient = VideoTvControlClient

@Deprecated("Use KtorVideoTvControlClient")
public typealias KtorTvControlClient = KtorVideoTvControlClient

@Deprecated("Use VideoTvPresentation")
public typealias TvPresentation = VideoTvPresentation
