// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package tv.nomercy.player.core.ports

public external interface JsMediaTimeRanges : JsAny {
	public val length: Int
}

@JsFun("(ranges, i) => ranges.start(i)")
internal external fun jsAudioRangeStart(
	ranges: JsMediaTimeRanges,
	index: Int,
): Double

@JsFun("(ranges, i) => ranges.end(i)")
internal external fun jsAudioRangeEnd(
	ranges: JsMediaTimeRanges,
	index: Int,
): Double

public external interface JsMediaError : JsAny {
	public val code: Int
	public val message: JsString?
}

public external interface JsMediaSettings : JsAny {
	public var volume: Double
	public var muted: Boolean
	public var playbackRate: Double
	public var preload: JsString
	public var crossOrigin: JsString?
}

public external interface JsMediaState : JsAny {
	public val duration: Double
	public val paused: Boolean
	public val ended: Boolean
	public val readyState: Int
	public val buffered: JsMediaTimeRanges
	public val seekable: JsMediaTimeRanges
	public val error: JsMediaError?
}

public external interface JsMediaEvents : JsAny {
	public fun addEventListener(
		type: JsString,
		listener: (JsAny) -> Unit,
	)

	public fun removeEventListener(
		type: JsString,
		listener: (JsAny) -> Unit,
	)
}

public external interface JsMediaElement :
	JsMediaSettings,
	JsMediaState,
	JsMediaEvents {
	public var src: JsString
	public var currentTime: Double

	public fun play(): JsAny?

	public fun pause()

	public fun load()
}

@JsFun("() => new Audio()")
internal external fun jsCreateAudioElement(): JsMediaElement

// `removeAttribute('src')` and not `src = ''`: an empty string is a relative URL
// the browser resolves against the page and then tries to fetch, which surfaces
// as a spurious media error on every stop.
@JsFun("(el) => { el.pause(); el.removeAttribute('src'); el.load(); }")
internal external fun jsResetMediaElement(el: JsMediaElement)
