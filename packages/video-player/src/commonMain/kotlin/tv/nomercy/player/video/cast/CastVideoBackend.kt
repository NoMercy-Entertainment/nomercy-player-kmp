// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CoroutineScope
import tv.nomercy.player.core.plugins.cast.CastBackend
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.core.ports.VideoBackend

internal class CastVideoBackend(
	inner: VideoBackend,
	scope: CoroutineScope,
) : VideoBackend by inner {
	val transport = CastBackend(inner, scope, silenceLocalOutput = true)

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	): Unit = transport.load(url, opts)

	override suspend fun play(): Unit = transport.play()

	override fun pause(): Unit = transport.pause()

	override fun stop(): Unit = transport.stop()

	override fun currentTime(): Double = transport.currentTime()

	override fun currentTime(seconds: Double): Unit = transport.currentTime(seconds)

	override fun volume(): Float = transport.volume()

	override fun volume(value: Float): Unit = transport.volume(value)

	override fun state(): BackendState = transport.state()

	override fun buffered(): Double = transport.buffered()

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	): Unit = transport.on(event, fn)

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	): Unit = transport.off(event, fn)

	override fun release(): Unit = transport.release()
}
