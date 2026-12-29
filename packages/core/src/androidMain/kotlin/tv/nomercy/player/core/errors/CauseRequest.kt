// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.errors

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException

// Both keep the request: the address, and on the first the headers too.
@OptIn(UnstableApi::class)
internal actual fun carriesRequest(cause: Throwable): Boolean =
	cause is HttpDataSource.HttpDataSourceException || cause is UnrecognizedInputFormatException
