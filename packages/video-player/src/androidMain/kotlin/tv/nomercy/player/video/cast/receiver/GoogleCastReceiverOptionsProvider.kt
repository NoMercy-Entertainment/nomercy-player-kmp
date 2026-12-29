// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import android.content.Context
import com.google.android.gms.cast.tv.CastReceiverOptions
import com.google.android.gms.cast.tv.ReceiverOptionsProvider
import tv.nomercy.player.core.plugins.cast.CAST_RECEIVER_NAMESPACE

/**
 * The television's Cast options.
 *
 * Google Cast builds this class by name from the app manifest, so an app
 * subclasses it with a constructor that takes no arguments, gives its own
 * [statusText] and names it in the `RECEIVER_OPTIONS_PROVIDER_CLASS_NAME` meta-data.
 */
public abstract class GoogleCastReceiverOptionsProvider(
	private val statusText: String? = null,
	private val customReceiverNamespace: String = CAST_RECEIVER_NAMESPACE,
) : ReceiverOptionsProvider {
	override fun getOptions(context: Context): CastReceiverOptions {
		val options = CastReceiverOptions.Builder(context).setCustomNamespaces(listOf(customReceiverNamespace))
		statusText?.let { options.setStatusText(it) }
		return options.build()
	}
}
