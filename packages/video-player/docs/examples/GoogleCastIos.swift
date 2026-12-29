// An example, not part of the library: no target compiles this file.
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
    private var answers: [GCKRequestID: (String?) -> Void] = [:]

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
        sessions.endSessionAndStopCasting(stopReceiver)
    }

    func load(load: GoogleCastLoad, done: @escaping (String?) -> Void) {
        guard let media, let url = URL(string: load.contentId) else {
            done("cast-no-session")
            return
        }
        let info = GCKMediaInformationBuilder(contentURL: url)
        info.contentType = load.contentType
        info.streamType = load.streamType == .live ? .live : .buffered
        let metadata = GCKMediaMetadata(metadataType: load.seriesTitle == nil ? .generic : .tvShow)
        if let title = load.title { metadata.setString(title, forKey: kGCKMetadataKeyTitle) }
        if let subtitle = load.subtitle { metadata.setString(subtitle, forKey: kGCKMetadataKeySubtitle) }
        if let series = load.seriesTitle { metadata.setString(series, forKey: kGCKMetadataKeySeriesTitle) }
        if let season = load.season { metadata.setInteger(season.intValue, forKey: kGCKMetadataKeySeasonNumber) }
        if let episode = load.episode { metadata.setInteger(episode.intValue, forKey: kGCKMetadataKeyEpisodeNumber) }
        for picture in load.images.compactMap({ URL(string: $0) }) {
            metadata.addImage(GCKImage(url: picture, width: 0, height: 0))
        }
        info.metadata = metadata
        info.customData = load.customData.flatMap { try? JSONSerialization.jsonObject(with: Data($0.utf8)) }

        let request = GCKMediaLoadRequestDataBuilder()
        request.mediaInformation = info.build()
        request.autoplay = NSNumber(value: load.autoplay)
        request.startTime = load.positionSeconds
        request.credentials = load.credentials?.credentials
        request.credentialsType = load.credentials?.credentialsType

        let sent = media.loadMedia(with: request.build())
        sent.delegate = self
        answers[sent.requestID] = done
    }

    // Every command and message answers: nil when taken, a reason when refused.
    func control(command: GoogleCastControl, done: @escaping (String?) -> Void) {
        var request: GCKRequest?
        switch command {
        case is GoogleCastControlPlay: request = media?.play()
        case is GoogleCastControlPause: request = media?.pause()
        case is GoogleCastControlStop: request = media?.stop()
        case let seek as GoogleCastControlSeek:
            let options = GCKMediaSeekOptions()
            options.interval = seek.positionSeconds
            request = media?.seek(with: options)
        case let volume as GoogleCastControlVolume: request = session?.setDeviceVolume(Float(volume.level))
        case let muted as GoogleCastControlMuted: request = session?.setDeviceMuted(muted.muted)
        case let picked as GoogleCastControlActiveTracks:
            request = media?.setActiveTrackIDs(picked.trackIds.map { NSNumber(value: $0.int64Value) })
        case let speed as GoogleCastControlPlaybackRate: request = media?.setPlaybackRate(Float(speed.rate))
        default: break
        }
        guard let request else {
            done("cast-no-session")
            return
        }
        request.delegate = self
        // The delegate below words every failure as a load; name the command that was refused.
        let name: String
        switch command {
        case is GoogleCastControlActiveTracks: name = "tracks"
        case is GoogleCastControlPlaybackRate: name = "rate"
        default: name = "command"
        }
        answers[request.requestID] = { reason in
            done(reason?.replacingOccurrences(of: "cast-load-", with: "cast-\(name)-"))
        }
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
                return CastTrack(id: Int64(track.identifier), type: type, language: track.languageCode, name: track.name)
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

    func send(namespace: String, json: String, done: @escaping (String?) -> Void) {
        var error: GCKError?
        let sent = channel.sendTextMessage(json, error: &error)
        done(sent ? nil : "cast-message-failed-\(error?.code ?? 0)")
    }

    private func joined(_ session: GCKCastSession) {
        session.add(channel)
        session.remoteMediaClient?.add(self)
        events?.onSession(
            deviceName: session.device.friendlyName,
            contentId: session.remoteMediaClient?.mediaStatus?.mediaInformation?.contentURL?.absoluteString
        )
    }

    private func answer(_ request: GCKRequest, _ reason: String?) {
        answers.removeValue(forKey: request.requestID)?(reason)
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
        answer(request, nil)
    }

    func request(_ request: GCKRequest, didFailWithError error: GCKError) {
        answer(request, "cast-load-failed-\(error.code)")
    }

    func request(_ request: GCKRequest, didAbortWith abortReason: GCKRequestAbortReason) {
        answer(request, "cast-load-aborted")
    }
}

extension GoogleCastIos: GCKGenericChannelDelegate {
    func cast(_ channel: GCKGenericChannel, didReceiveTextMessage message: String, withNamespace protocolNamespace: String) {
        events?.onMessage(namespace: protocolNamespace, json: message)
    }
}
