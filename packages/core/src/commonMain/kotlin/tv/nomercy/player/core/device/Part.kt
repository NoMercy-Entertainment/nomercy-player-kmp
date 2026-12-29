// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

// Generated from the player contract (nomercy-player-conformance, contract/source).
// Do not edit: change the source and run `yarn generate:code`.

package tv.nomercy.player.core.device

/** Where playback can break. The order of the source parts is the order a refusal is explained. */
public enum class Part(
	public val id: String,
) {
	/** The file or stream format around the picture and the sound. */
	CONTAINER("container"),

	/** What turns the video data into pictures. */
	VIDEO_DECODER("video_decoder"),

	/** What shows the picture. */
	SCREEN("screen"),

	/** What turns the sound data into samples. */
	SOUND_DECODER("sound_decoder"),

	/** What plays the sound out. */
	SOUND_OUTPUT("sound_output"),

	/** The network between the server and the player. */
	LINE("line"),

	/** The server that gives the source. */
	SERVER("server"),

	/** The engine that plays the source. */
	ENGINE("engine"),
}
