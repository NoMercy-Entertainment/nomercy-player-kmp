# Casting to a television

The library has two cast transports.

- **Google Cast** is the one for every app. It serves a web receiver and your own
  Android TV app. See the last part of this page.
- **The local-network transport** is NoMercy's own: its discovery name
  `_nomercy._tcp`, its lock and its television waker. An app that does not choose
  it starts no discovery, takes no lock and scans nothing.

## The local-network transport

Casting sends a film to a television and turns the phone into a remote control.
It is not screen mirroring and it is not streaming through a Chromecast: the set
fetches and plays the film with its own player, and this device sends it commands
over the set's control protocol.

That distinction is the whole design. While a cast is running, every local
transport action is intercepted and prevented before it reaches the engine here,
then sent to the television instead — so this device never decodes a frame and
never plays a second copy of the film into the room.

## Using it

```kotlin
val plugin = videoCastPlugin(
    host = device.host,
    port = device.port,
    scope = playerScope,
    token = { session.accessToken },
)

player.addPlugin(plugin)
plugin.startCast(device, deepLinkFor(item))
```

`device` comes from `defaultDeviceDiscovery()`, which browses the local network.
Everything below that call — a control client, a controller, a plugin — is
assembled for you, and the same call works on every platform.

## What each platform can do

| | Find a television | Wake a sleeping panel | Control one |
| --- | --- | --- | --- |
| Android | yes | not built | yes |
| iOS and tvOS | not built | not applicable | yes |
| Desktop | not built | not applicable | yes |

Control is portable because the protocol is ordinary HTTP and an event stream.
Finding and waking are not, and where they are missing they answer with an empty
list or an unsupported outcome rather than an error — a television reached by
some other route still works.

Waking is Android-only by nature: it goes through a Chromecast to turn the panel
on and start the application, and no other platform has that path. It is
deliberately wake-only and never loads media, because media reaching the set that
way would be the second renderer this design exists to avoid.

## Talking to an older or newer television

Self-hosted installs update on their own schedule, so the two ends being
different ages is the normal case.

Every field the set sends has a default here, so an older television's partial
frame still decodes. Unknown fields are ignored, so a newer one's extra data does
not break anything. A frame this build does not recognise is named rather than
dropped silently. And a malformed frame is skipped rather than thrown, because
the event stream is one long connection — an exception would end the whole
subscription over a single bad frame, leaving the set playing and this device no
longer listening.

One case is deliberately conservative. A playback state this build has never
heard of drops that frame rather than falling back to a default, because the
default is idle and a television that is playing drawn as stopped is worse than
one drawn a few seconds out of date.

## Google Cast, to a web receiver or to your own TV app

The second way to cast needs no protocol of your own. The same messages serve a
web page and a phone, and a web receiver and an Android TV app.

### Sending

```kotlin
val framework = AndroidGoogleCast(context, showPicker = { openCastPicker() })
val session = GoogleCastSession(framework = framework, scope = playerScope)
player.addPlugin(CastSenderPlugin(player, playerScope, session))
player.setup(
    PlayerConfig(
        cast = CastConfig(
            receiverApplicationId = "ABCD1234",
            androidReceiverCompatible = true,
            credentials = { CastCredentials(auth.freshToken(), "bearer") },
        ),
    ),
)
```

`cast` in the player's setup is the web's `cast`. `disconnect(stopReceiver = false)`
leaves the television playing and this player paused at its position.

Name a `GoogleCastOptionsProvider` subclass in the phone app's manifest. With
`androidReceiverCompatible`, a television that has your app opens it; any other
opens your web receiver.

The credentials function is asked when the picker opens, with every load, and
again when the receiver asks. Never put the value in a log or an address.

On iOS the library gives the seam, not the adapter: Google's SDK is a framework
that an app adds itself. Implement `GoogleCastFramework` over it;
[`examples/GoogleCastIos.swift`](examples/GoogleCastIos.swift) is a start and is
not compiled here. The session's rules are tested against a fake of the seam.

### What goes with a load

The receiver is another device, so every address goes to it whole: the media
address is joined to the player's `baseUrl`, the picture to the image base.

The load carries the title, the item's picture (`image`, else `poster`, else
`thumbnail`; a track's `image`, else `cover`) and, for an episode, the series as
`subtitle` and `seriesTitle` with `season` and `episode`. A `.m3u8` or `.mpd`
path gets its streaming content type when the item and the options name none.

### When a cast fails

Every failure reaches `cast:error` or `cast:unsupported` with a reason. On
`cast:error` the error is a `PlayerError`, and its `code` says what failed.

| Code | When |
| --- | --- |
| `cast:discovery/failed` | Google Cast cannot start on this device |
| `cast:receiver/unsupported` | The sender plugin was given no cast session |
| `cast:receiver/launch-failed` | The receiver app refuses to start |
| `cast:receiver/launch-timeout` | A start gets no answer in 30 s |
| `cast:receiver/no-ack` | A load gets no answer in 30 s |
| `cast:command/refused` | The receiver refuses a load, a command or a message |
| `cast:session/lost` | The session ends with an error |
| `core:auth/refresh-failed` | Your credentials function fails or is slow |
| `core:media/load-failed` | The receiver cannot load or play the item |

The first two are in `CastErrorCodes` with the other `cast:` codes; the last two
are in `CoreErrorCodes`. The web library's `code` uses the same names.

### Receiving on Android TV

```kotlin
val tv = AndroidGoogleCastTv(context)
val transport = GoogleCastReceiverTransport(tv, scope, signIn = { credentials, _ ->
    auth.signInWith(credentials.credentials)
})
```

Give `transport` to the receiver in place of another `ReceiverTransport`. The
app also has to:

- name a `GoogleCastReceiverOptionsProvider` subclass in its manifest,
- declare the `com.google.android.gms.cast.tv.action.LOAD` intent filter,
- pass a launch or new intent to `tv.onNewIntent(intent)`, on the main thread.

Which app may open on a television is set in the Google Cast developer console,
under the same application id as the web receiver.

## Casting and Connect are not the same thing

Connect is music across several devices over a server-authoritative SignalR hub.
Cast is video to one television over its own HTTP protocol. They share nothing
below the plugin base class, and folding them together would give both the
constraints of the other.
