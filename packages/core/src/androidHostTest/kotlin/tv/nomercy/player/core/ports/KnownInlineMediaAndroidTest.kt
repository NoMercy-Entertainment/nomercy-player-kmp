// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertContentEquals

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownInlineMediaAndroidTest {
	// access-and-input/data-uri
	@Test
	fun inlineMediaReadsTheWholePayloadOrJustTheRequestedBytes() {
		val context = ApplicationProvider.getApplicationContext<Context>()
		val media = SeekPrefetcher(context, DefaultDataSource.Factory(context))
		val address = Uri.parse("data:audio/wav;base64,AAECA/7/")
		try {
			fun read(spec: DataSpec): ByteArray =
				DataSourceInputStream(media.playback.createDataSource(), spec).use { it.readBytes() }

			assertContentEquals(byteArrayOf(0, 1, 2, 3, -2, -1), read(DataSpec(address)))
			assertContentEquals(byteArrayOf(2, 3, -2), read(DataSpec(address, 2L, 3L)))
		} finally {
			media.release()
		}
	}
}
