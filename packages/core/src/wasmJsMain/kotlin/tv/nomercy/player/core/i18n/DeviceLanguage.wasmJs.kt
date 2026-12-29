// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.i18n

@JsFun("() => Intl.DateTimeFormat().resolvedOptions().locale")
private external fun browserLanguage(): JsString

internal actual fun deviceLanguageTag(): String = browserLanguage().toString()
