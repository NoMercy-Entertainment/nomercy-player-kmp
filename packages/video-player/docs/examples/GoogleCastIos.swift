// An example, not part of the library: no target compiles this file. Its types are
// checked against `GoogleCastStub.swift` by `check-cast-example.sh`.
//
// `GoogleCastFramework` over the Google Cast iOS SDK. Copy it into your app and add
// the SDK there; this library does not depend on it. The adapter only passes calls
// through: late, double and lost answers are handled by `GoogleCastSession`.
//
// Before you start it, set up `GCKCastContext` with your receiver id, and with
// `launchOptions.androidReceiverCompatible` when your Android TV app may open.

import GoogleCast
import NoMercyVideoPlayer

final class GoogleCastIos: NSObject, GoogleCastFramework {
    private let channel: GCKGenericChannel
    private weak var events: GoogleCastEvents?
    // The name of the command goes into its error code, the same codes as on Android.
    private var waiting: [GCKRequestID: (name: String, done: (String?) -> Void)] = [:]

    init(customReceiverNamespace: String) {
        channel = GCKGenericChannel(namespace: customReceiverNamespace)
        super.init()
        channel.delegate = self
    }

    private var sessions: GCKSessionManager { GCKCastContext.sharedInstance().sessionManager }
    private var session: GCKCastSession? { sessions.currentCastSession }
    private var media: GCKRemoteMediaClient? { session?.remoteMediaClient }

    func start(receiverApplicationId: String, androidReceiverCompatible: Bool, events: GoogleCastEvents) {
        self.events = events
        sessions.add(self)
        GCKCastContext.sharedInstance().discoveryManager.startDiscovery()
        events.onAvailability(available: GCKCastContext.sharedInstance().castState != .noDevicesAvailable)
        if let running = session { joined(running) }
    }

    func stop() {
        events = nil
        media?.remove(self)
        sessions.remove(self)
    }

    func pickDevice(credentials: CastCredentials?) {
        if let credentials {
            let data = GCKCredentialsData(credentials: credentials.credentials, type: credentials.credentialsType)
            GCKCastContext.sharedInstance().setLaunch(data)
        }
        GCKCastContext.sharedInstance().presentCastDialog()
    }

    func endSession(stopReceiver: Bool) {
        _ = sessions.endSessionAndStopCasting(stopReceiver)
    }

    func load(load: GoogleCastLoad, done: @escaping (String?) -> Void) {
        guard let media else {
            done("cast-no-session")
            return
        }
        guard let url = URL(string: load.contentId) else {
            done("cast-load-failed")
            return
        }
        let info = GCKMediaInformationBuilder(contentURL: url)
        info.contentType = load.contentType
        info.streamType = load.streamType == .live ? .live : .buffered
        info.metadata = metadata(of: load)
        info.customData = load.customData.flatMap { try? JSONSerialization.jsonObject(with: Data($0.utf8)) }
        if !load.tracks.isEmpty { info.mediaTracks = load.tracks.compactMap(mediaTrack) }

        let request = GCKMediaLoadRequestDataBuilder()
        request.mediaInformation = info.build()
        request.autoplay = NSNumber(value: load.autoplay)
        request.startTime = load.positionSeconds
        if !load.activeTrackIds.isEmpty {
            request.activeTrackIDs = load.activeTrackIds.map { NSNumber(value: $0.int64Value) }
        }
        request.credentials = load.credentials?.credentials
        request.credentialsType = load.credentials?.credentialsType

        wait(for: media.loadMedia(with: request.build()), as: "load", done: done)
    }

    // Every command and message answers: nil when taken, a reason when refused.
    func control(command: GoogleCastControl, done: @escaping (String?) -> Void) {
        let sent: (name: String, request: GCKRequest?)
        switch command {
        case is GoogleCastControlPlay: sent = ("play", media?.play())
        case is GoogleCastControlPause: sent = ("pause", media?.pause())
        case is GoogleCastControlStop: sent = ("stop", media?.stop())
        case let seek as GoogleCastControlSeek:
            let options = GCKMediaSeekOptions()
            options.interval = seek.positionSeconds
            sent = ("seek", media?.seek(with: options))
        case let volume as GoogleCastControlVolume:
            sent = ("volume", session?.setDeviceVolume(Float(volume.level)))
        case let muted as GoogleCastControlMuted:
            sent = ("mute", session?.setDeviceMuted(muted.muted))
        case let picked as GoogleCastControlActiveTracks:
            sent = ("tracks", media?.setActiveTrackIDs(picked.trackIds.map { NSNumber(value: $0.int64Value) }))
        case let speed as GoogleCastControlPlaybackRate:
            sent = ("rate", media?.setPlaybackRate(Float(speed.rate)))
        default: sent = ("command", nil)
        }
        guard let request = sent.request else {
            done("cast-no-session")
            return
        }
        wait(for: request, as: sent.name, done: done)
    }

    func send(namespace: String, json: String, done: @escaping (String?) -> Void) {
        guard session != nil else {
            done("cast-no-session")
            return
        }
        var error: GCKError?
        let sent = channel.sendTextMessage(json, error: &error)
        done(sent ? nil : "cast-message-failed-\(error?.code ?? 0)")
    }

    private func metadata(of load: GoogleCastLoad) -> GCKMediaMetadata {
        let metadata = GCKMediaMetadata(metadataType: load.seriesTitle == nil ? .generic : .tvShow)
        if let title = load.title { metadata.setString(title, forKey: kGCKMetadataKeyTitle) }
        if let subtitle = load.subtitle { metadata.setString(subtitle, forKey: kGCKMetadataKeySubtitle) }
        if let series = load.seriesTitle { metadata.setString(series, forKey: kGCKMetadataKeySeriesTitle) }
        if let season = load.season { metadata.setInteger(season.intValue, forKey: kGCKMetadataKeySeasonNumber) }
        if let episode = load.episode { metadata.setInteger(episode.intValue, forKey: kGCKMetadataKeyEpisodeNumber) }
        for picture in load.images.compactMap({ URL(string: $0) }) {
            metadata.addImage(GCKImage(url: picture, width: 0, height: 0))
        }
        return metadata
    }

    private func mediaTrack(_ track: CastTrack) -> GCKMediaTrack? {
        let text = track.type == .text
        return GCKMediaTrack(
            identifier: Int(track.id),
            contentIdentifier: track.url,
            contentType: track.contentType ?? "",
            type: text ? .text : .audio,
            textSubtype: text ? .subtitles : .unknown,
            name: track.name,
            languageCode: track.language,
            customData: nil
        )
    }

    // Call it from every status update and from the session's device volume callback.
    private func reportSettings() {
        guard let session else { return }
        let status = session.remoteMediaClient?.mediaStatus
        let tracks = status?.mediaInformation.map { information in
            (information.mediaTracks ?? []).compactMap { track -> CastTrack? in
                let type: CastTrackType
                switch track.type {
                case .audio: type = .audio
                case .text: type = .text
                default: return nil
                }
                return CastTrack(
                    id: Int64(track.identifier),
                    type: type,
                    language: track.languageCode,
                    name: track.name,
                    url: track.contentIdentifier,
                    contentType: track.contentType
                )
            }
        }
        events?.onSettings(settings: CastReceiverSettings(
            volume: KotlinDouble(value: Double(session.currentDeviceVolume)),
            muted: KotlinBoolean(value: session.currentDeviceMuted),
            playbackRate: status.map { KotlinDouble(value: Double($0.playbackRate)) },
            tracks: tracks,
            activeTrackIds: (status?.activeTrackIDs ?? []).map { KotlinLong(value: $0.int64Value) }
        ))
    }

    private func joined(_ session: GCKCastSession) {
        session.add(channel)
        session.remoteMediaClient?.add(self)
        events?.onSession(
            deviceName: session.device.friendlyName,
            contentId: session.remoteMediaClient?.mediaStatus?.mediaInformation?.contentURL?.absoluteString
        )
    }

    private func wait(for request: GCKRequest, as name: String, done: @escaping (String?) -> Void) {
        request.delegate = self
        waiting[request.requestID] = (name, done)
    }

    private func answer(_ request: GCKRequest, failedWith code: Int?) {
        guard let asked = waiting.removeValue(forKey: request.requestID) else { return }
        asked.done(code.map { "cast-\(asked.name)-failed-\($0)" })
    }
}

extension GoogleCastIos: GCKSessionManagerListener {
    func sessionManager(_ sessionManager: GCKSessionManager, willStart session: GCKCastSession) {
        events?.onSessionStarting()
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didStart session: GCKCastSession) {
        joined(session)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didResumeCastSession session: GCKCastSession) {
        joined(session)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, castSession session: GCKCastSession, didReceiveDeviceVolume volume: Float, muted: Bool) {
        reportSettings()
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didFailToStart session: GCKCastSession, withError error: Error) {
        events?.onSessionFailed(reason: "cast-start-failed-\((error as NSError).code)")
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didEnd session: GCKCastSession, withError error: Error?) {
        events?.onSessionEnded(reason: error.map { "cast-session-lost-\(($0 as NSError).code)" })
    }
}

extension GoogleCastIos: GCKRemoteMediaClientListener {
    func remoteMediaClient(_ client: GCKRemoteMediaClient, didUpdate mediaStatus: GCKMediaStatus?) {
        guard let status = mediaStatus else { return }
        if let playing = status.mediaInformation?.contentURL?.absoluteString {
            events?.onMediaChanged(contentId: playing)
        }
        reportSettings()
        let state: CastPlaybackState
        switch status.playerState {
        case .playing: state = .playing
        case .paused: state = .paused
        case .buffering, .loading: state = .buffering
        case .idle where status.idleReason == .finished: state = .ended
        default: return
        }
        events?.onStatus(
            positionSeconds: client.approximateStreamPosition(),
            durationSeconds: status.mediaInformation.map { KotlinDouble(value: $0.streamDuration) },
            state: state
        )
    }
}

extension GoogleCastIos: GCKRequestDelegate {
    func requestDidComplete(_ request: GCKRequest) {
        answer(request, failedWith: nil)
    }

    func request(_ request: GCKRequest, didFailWithError error: GCKError) {
        answer(request, failedWith: error.code)
    }

    func request(_ request: GCKRequest, didAbortWith abortReason: GCKRequestAbortReason) {
        answer(request, failedWith: abortReason.rawValue)
    }
}

extension GoogleCastIos: GCKGenericChannelDelegate {
    func cast(_ channel: GCKGenericChannel, didReceiveTextMessage message: String, withNamespace protocolNamespace: String) {
        events?.onMessage(namespace: protocolNamespace, json: message)
    }
}
