// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import tv.nomercy.player.core.plugin.TransportCommands
import tv.nomercy.player.core.plugin.VolumeCommands

internal class FakeSession : CastSession {
	var connected: Boolean = false
	var loaded: CastMediaInfo? = null
	var loadedAt: Double = 0.0
	var loads: Int = 0
	val commands: MutableList<String> = mutableListOf()
	val nowPlayingUpdates: MutableList<Pair<String, CastMediaMetadata>> = mutableListOf()
	var updateFailure: Throwable? = null
	val messages: MutableList<Pair<String, String>> = mutableListOf()
	private val messageListeners: MutableList<Pair<String, (String) -> Unit>> = mutableListOf()
	private var listener: ((CastSenderEvents) -> Unit)? = null

	override fun isConnected(): Boolean = connected

	override fun deviceName(): String? = "Living room"

	override suspend fun connect() {
		connected = true
	}

	override suspend fun disconnect() {
		connected = false
	}

	val stopRequests: MutableList<Boolean> = mutableListOf()
	var configured: CastConfig? = null

	override suspend fun disconnect(stopReceiver: Boolean) {
		stopRequests += stopReceiver
		disconnect()
	}

	override fun configure(
		config: CastConfig?,
		receiverApplicationId: String?,
	) {
		configured = config
	}

	override suspend fun load(
		media: CastMediaInfo,
		positionSeconds: Double,
	) {
		loaded = media
		loadedAt = positionSeconds
		loads += 1
	}

	override suspend fun updateNowPlaying(
		contentId: String,
		metadata: CastMediaMetadata,
	) {
		updateFailure?.let { throw it }
		nowPlayingUpdates += contentId to metadata
	}

	override suspend fun sendMessage(
		namespace: String,
		json: String,
	) {
		messages += namespace to json
	}

	override fun observeMessages(
		namespace: String,
		listener: (String) -> Unit,
	): () -> Unit {
		val entry = namespace to listener
		messageListeners += entry
		return { messageListeners -= entry }
	}

	override suspend fun play() {
		commands += "play"
	}

	override suspend fun pause() {
		commands += "pause"
	}

	override suspend fun stop() {
		commands += "stop"
	}

	override suspend fun seekTo(positionSeconds: Double) {
		commands += "seek:$positionSeconds"
	}

	override suspend fun setVolume(level: Double) {
		commands += "volume:$level"
	}

	override suspend fun setMuted(muted: Boolean) {
		commands += "muted:$muted"
	}

	override fun observe(listener: (CastSenderEvents) -> Unit): () -> Unit {
		this.listener = listener
		return { this.listener = null }
	}

	fun report(event: CastSenderEvents) {
		listener?.invoke(event)
	}

	fun receive(
		namespace: String,
		json: String,
	) {
		messageListeners.filter { it.first == namespace }.forEach { it.second(json) }
	}
}

internal class StartedFramework : GoogleCastFramework {
	val receiverApplicationIds: MutableList<String> = mutableListOf()

	override fun start(
		receiverApplicationId: String,
		androidReceiverCompatible: Boolean,
		events: GoogleCastEvents,
	) {
		receiverApplicationIds += receiverApplicationId
	}

	override fun stop(): Unit = Unit

	override fun pickDevice(credentials: CastCredentials?): Unit = Unit

	override fun endSession(stopReceiver: Boolean): Unit = Unit

	override fun load(
		load: GoogleCastLoad,
		done: (reason: String?) -> Unit,
	): Unit = Unit

	override fun control(
		command: GoogleCastControl,
		done: (reason: String?) -> Unit,
	): Unit = Unit

	override fun send(
		namespace: String,
		json: String,
		done: (reason: String?) -> Unit,
	): Unit = Unit
}

internal class RecordingTransport : TransportCommands {
	val calls: MutableList<String> = mutableListOf()

	override fun play() {
		calls += "play"
	}

	override fun pause() {
		calls += "pause"
	}

	override fun stop() {
		calls += "stop"
	}

	override fun seekTo(positionMs: Long) {
		calls += "seek:$positionMs"
	}
}

internal class RecordingVolume : VolumeCommands {
	val calls: MutableList<String> = mutableListOf()

	override fun volume(level: Int) {
		calls += "volume:$level"
	}

	override fun mute() {
		calls += "mute"
	}

	override fun unmute() {
		calls += "unmute"
	}
}
