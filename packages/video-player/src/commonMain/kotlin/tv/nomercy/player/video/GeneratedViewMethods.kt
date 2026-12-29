// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.video

internal interface FullscreenMethods {
	/** Whether the picture fills the screen; with a value, change that. */
	fun fullscreen(): FullscreenState

	fun fullscreen(state: FullscreenState)

	fun fullscreen(active: Boolean)

	/** Switch fullscreen on or off. */
	fun toggleFullscreen()
}

internal interface PipMethods {
	/** Whether the picture floats in its own window; with a value, change that. */
	fun pip(): PipState

	fun pip(state: PipState)

	fun pip(active: Boolean)

	/** Switch picture in picture on or off. */
	fun togglePip()
}

internal interface TheaterMethods {
	/** Whether the player takes the wide layout; with a value, change that. */
	fun theater(): TheaterState

	fun theater(state: TheaterState)

	fun theater(active: Boolean)

	/** Switch the wide layout on or off. */
	fun toggleTheater()
}

internal interface PictureMethods {
	/** How the picture is stretched into its frame; with a value, change it. */
	fun aspectRatio(): Stretching

	fun aspectRatio(value: Stretching)

	/** Go to the next way of stretching the picture. */
	fun cycleAspectRatio()

	/** Where the picture sits inside the player. */
	fun videoRect(): VideoRect?

	fun videoRect(value: VideoRect?)
}

/** How the picture is shown. */
internal interface VideoViewMethods :
	FullscreenMethods,
	PipMethods,
	TheaterMethods,
	PictureMethods

/** Compiles only while [NMVideoPlayer] has every method above. */
internal class VideoViewMethodsProof(
	private val player: NMVideoPlayer,
) : VideoViewMethods {
	override fun fullscreen(): FullscreenState = player.fullscreen()

	override fun fullscreen(state: FullscreenState): Unit = player.fullscreen(state)

	override fun fullscreen(active: Boolean): Unit = player.fullscreen(active)

	override fun toggleFullscreen(): Unit = player.toggleFullscreen()

	override fun pip(): PipState = player.pip()

	override fun pip(state: PipState): Unit = player.pip(state)

	override fun pip(active: Boolean): Unit = player.pip(active)

	override fun togglePip(): Unit = player.togglePip()

	override fun theater(): TheaterState = player.theater()

	override fun theater(state: TheaterState): Unit = player.theater(state)

	override fun theater(active: Boolean): Unit = player.theater(active)

	override fun toggleTheater(): Unit = player.toggleTheater()

	override fun aspectRatio(): Stretching = player.aspectRatio()

	override fun aspectRatio(value: Stretching): Unit = player.aspectRatio(value)

	override fun cycleAspectRatio(): Unit = player.cycleAspectRatio()

	override fun videoRect(): VideoRect? = player.videoRect()

	override fun videoRect(value: VideoRect?): Unit = player.videoRect(value)
}
