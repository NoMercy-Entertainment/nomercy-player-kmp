// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.thumbnails

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.nomercy.player.core.cues.SpriteCue
import java.io.ByteArrayOutputStream
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KnownPreviewBoundsAndroidTest {
	// seek/preview-bounds
	@Test
	fun onlyTheCurrentAndNextRowsAreReadyAfterOnePointerMove() {
		runBlocking {
			withTimeout(5_000L) {
				coroutineScope { checkRows() }
			}
		}
	}

	private suspend fun CoroutineScope.checkRows() {
		val frames =
			List(4) { row ->
				SpriteCue(row.toDouble(), row + 1.0, "sheet.png", 0, row * EDGE, EDGE, EDGE)
			}
		val source = assertNotNull(spriteTileSource(sheet(), frames, this))
		val jobs = checkNotNull(coroutineContext[Job])
		try {
			source.frame(0)
			jobs.children.toList().joinAll()
			assertNotNull(source.frame(0))
			assertNotNull(source.frame(1))
			assertNull(source.frame(2))
		} finally {
			jobs.children.toList().joinAll()
			source.release()
		}
	}

	private fun sheet(): ByteArray {
		val bitmap = Bitmap.createBitmap(EDGE, EDGE * 4, Bitmap.Config.ARGB_8888)
		val bytes = ByteArrayOutputStream()
		check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
		bitmap.recycle()
		return bytes.toByteArray()
	}

	private companion object {
		const val EDGE = 16
	}
}
