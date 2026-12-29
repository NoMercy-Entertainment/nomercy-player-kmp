// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.scenarios

private const val MEDIA = "https://media.example.com"
private const val FIRST = "$MEDIA/a.mp4"

/** Known bugs of every player: what goes wrong today against the right promise. A fixed bug fails the test. */
internal val BUGS_OF_EVERY_PLAYER: Map<String, List<String>> =
	mapOf(
		// TimeController.kt:291 limits a seek below 0 and not past the end.
		"controls/seek-stays-inside" to
			listOf(
				"""event {"name":"seek","with":{"time":100}} did not come in order; "seek" came with """ +
					"[SeekPosition(time=150.0, source=null), SeekPosition(time=0.0, source=null)]",
			),
		// GeneratedPlaybackMethods.kt:22 steps 10 seconds by default; the web steps 5.
		"controls/step-from-current-place" to listOf("seconds should be 65, is 70"),
		// LifecycleController.kt:135 ends a disposed player with its play state still playing.
		"lifecycle/dispose-while-loading" to listOf("playing should be false, is true"),
		// LifecycleController.kt:70, setup loads no first item at ready.
		"lifecycle/paused-item-ready" to
			listOf("""event {"name":"mediaReady"} did not come in order; "mediaReady" came with []"""),
		// QueueController.kt:183, seekToIndex moves the cursor and loads nothing.
		"queue/jump-loads-item" to
			listOf("should have opened [$FIRST, $MEDIA/chapters.mp4], opened [$FIRST]"),
		// LifecycleController.kt:70, setup loads no first item at ready.
		"queue/load-refused" to listOf("should have opened [$FIRST], opened []"),
		// LifecycleController.kt:70, setup loads no first item at ready.
		"queue/picked-item-plays" to listOf("should have opened [$FIRST, $MEDIA/b.mp4], opened [$MEDIA/b.mp4]"),
	)
