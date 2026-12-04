// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.session

import tv.nomercy.player.core.events.EventKey
import tv.nomercy.player.core.plugin.MediaSessionPlugin
import tv.nomercy.player.core.plugin.pluginEventKey

/**
 * The names the media-session plugin emits under, the web's `MediaSessionEvents`.
 *
 * [Metadata] is what the plugin emits itself; [MetadataOnPlayer] is the
 * namespaced name another plugin (the cast sender) subscribes to.
 */
public object MediaSessionEventKeys {

    /** New now-playing metadata was announced; the cast sender follows it. */
    public val Metadata: EventKey<MediaSessionMetadata> = EventKey("metadata")

    public val MetadataOnPlayer: EventKey<MediaSessionMetadata> =
        pluginEventKey(MediaSessionPlugin.Manifest, "metadata")
}
