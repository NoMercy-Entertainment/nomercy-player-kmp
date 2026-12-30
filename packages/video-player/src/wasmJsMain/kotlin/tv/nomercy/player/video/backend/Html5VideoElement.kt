// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package tv.nomercy.player.video.backend

import tv.nomercy.player.core.ports.JsMediaElement

internal external interface JsTextTrack : JsAny {
	val kind: JsString
	val language: JsString?
	val label: JsString?
	var mode: JsString
}

internal external interface JsTextTrackList : JsAny {
	val length: Int
}

@JsFun("(list, i) => list[i]")
internal external fun jsTextTrackAt(
	list: JsTextTrackList,
	index: Int,
): JsTextTrack

internal external interface JsAudioTrack : JsAny {
	val id: JsString
	val language: JsString?
	val label: JsString?
	var enabled: Boolean
}

internal external interface JsAudioTrackList : JsAny {
	val length: Int
}

@JsFun("(list, i) => list[i]")
internal external fun jsAudioTrackAt(
	list: JsAudioTrackList,
	index: Int,
): JsAudioTrack

internal external interface JsVideoPicture : JsAny {
	val videoWidth: Int
	val videoHeight: Int
	val textTracks: JsTextTrackList
	val audioTracks: JsAudioTrackList?
}

internal external interface JsVideoElement :
	JsMediaElement,
	JsVideoPicture

@JsFun("() => document.createElement('video')")
internal external fun jsCreateVideoElement(): JsVideoElement
