// Declarations only, so `check-cast-example.sh` can type-check `GoogleCastIos.swift`
// without the vendor SDK. Add a declaration here, as the SDK has it, when the example
// uses a new one.
@_exported import Foundation

public typealias GCKRequestID = Int
public let kGCKMetadataKeyTitle = "title"
public let kGCKMetadataKeySubtitle = "subtitle"
public let kGCKMetadataKeySeriesTitle = "series"
public let kGCKMetadataKeySeasonNumber = "season"
public let kGCKMetadataKeyEpisodeNumber = "episode"

public protocol GCKSessionManagerListener: AnyObject {}
public protocol GCKRemoteMediaClientListener: AnyObject {}
public protocol GCKRequestDelegate: AnyObject {}
public protocol GCKGenericChannelDelegate: AnyObject {}

public enum GCKRequestAbortReason: Int { case replaced = 1 }
public enum GCKCastState { case noDevicesAvailable, connected }
public enum GCKMediaStreamType { case buffered, live }
public enum GCKMediaMetadataType { case generic, tvShow }
public enum GCKMediaPlayerState { case playing, paused, buffering, loading, idle, unknown }
public enum GCKMediaPlayerIdleReason { case finished, none }
public enum GCKMediaTrackType { case text, audio, video, unknown }
public enum GCKMediaTextTrackSubtype { case subtitles, captions, unknown }

public class GCKError: NSError, @unchecked Sendable {}

public class GCKRequest: NSObject {
    public var requestID: GCKRequestID = 0
    public weak var delegate: GCKRequestDelegate?
}

public class GCKGenericChannel: NSObject {
    public weak var delegate: GCKGenericChannelDelegate?
    public init(namespace: String) {}
    public func sendTextMessage(_ message: String, error: inout GCKError?) -> Bool { true }
}

public class GCKImage: NSObject {
    public init(url: URL, width: Int, height: Int) {}
}

public class GCKMediaMetadata: NSObject {
    public init(metadataType: GCKMediaMetadataType) {}
    public func setString(_ value: String, forKey key: String) {}
    public func setInteger(_ value: Int, forKey key: String) {}
    public func addImage(_ image: GCKImage) {}
}

public class GCKMediaTrack: NSObject {
    public var identifier: Int = 0
    public var contentIdentifier: String?
    public var contentType: String = ""
    public var type: GCKMediaTrackType = .unknown
    public var languageCode: String?
    public var name: String?

    public init?(
        identifier: Int,
        contentIdentifier: String?,
        contentType: String,
        type: GCKMediaTrackType,
        textSubtype: GCKMediaTextTrackSubtype,
        name: String?,
        languageCode: String?,
        customData: Any?
    ) {}
}

public class GCKMediaInformation: NSObject {
    public var contentURL: URL?
    public var streamDuration: TimeInterval = 0
    public var mediaTracks: [GCKMediaTrack]?
}

public class GCKMediaInformationBuilder: NSObject {
    public var contentType: String?
    public var streamType: GCKMediaStreamType = .buffered
    public var metadata: GCKMediaMetadata?
    public var mediaTracks: [GCKMediaTrack]?
    public var customData: Any?
    public init(contentURL: URL) {}
    public func build() -> GCKMediaInformation { GCKMediaInformation() }
}

public class GCKMediaLoadRequestData: NSObject {}

public class GCKMediaLoadRequestDataBuilder: NSObject {
    public var mediaInformation: GCKMediaInformation?
    public var autoplay: NSNumber?
    public var startTime: TimeInterval = 0
    public var activeTrackIDs: [NSNumber]?
    public var credentials: String?
    public var credentialsType: String?
    public func build() -> GCKMediaLoadRequestData { GCKMediaLoadRequestData() }
}

public class GCKMediaSeekOptions: NSObject {
    public var interval: TimeInterval = 0
}

public class GCKMediaStatus: NSObject {
    public var playerState: GCKMediaPlayerState = .unknown
    public var idleReason: GCKMediaPlayerIdleReason = .none
    public var mediaInformation: GCKMediaInformation?
    public var activeTrackIDs: [NSNumber]?
    public var playbackRate: Float = 1
}

public class GCKRemoteMediaClient: NSObject {
    public var mediaStatus: GCKMediaStatus?
    public func add(_ listener: GCKRemoteMediaClientListener) {}
    public func remove(_ listener: GCKRemoteMediaClientListener) {}
    public func loadMedia(with request: GCKMediaLoadRequestData) -> GCKRequest { GCKRequest() }
    public func play() -> GCKRequest { GCKRequest() }
    public func pause() -> GCKRequest { GCKRequest() }
    public func stop() -> GCKRequest { GCKRequest() }
    public func seek(with options: GCKMediaSeekOptions) -> GCKRequest { GCKRequest() }
    public func setActiveTrackIDs(_ activeTrackIDs: [NSNumber]?) -> GCKRequest { GCKRequest() }
    public func setPlaybackRate(_ rate: Float) -> GCKRequest { GCKRequest() }
    public func approximateStreamPosition() -> TimeInterval { 0 }
}

public class GCKDevice: NSObject {
    public var friendlyName: String?
}

public class GCKCastSession: NSObject {
    public var remoteMediaClient: GCKRemoteMediaClient?
    public var device = GCKDevice()
    public var currentDeviceVolume: Float = 1
    public var currentDeviceMuted = false
    public func add(_ channel: GCKGenericChannel) {}
    public func setDeviceVolume(_ volume: Float) -> GCKRequest { GCKRequest() }
    public func setDeviceMuted(_ muted: Bool) -> GCKRequest { GCKRequest() }
}

public class GCKSessionManager: NSObject {
    public var currentCastSession: GCKCastSession?
    public func add(_ listener: GCKSessionManagerListener) {}
    public func remove(_ listener: GCKSessionManagerListener) {}
    public func endSessionAndStopCasting(_ stop: Bool) -> Bool { true }
}

public class GCKDiscoveryManager: NSObject {
    public func startDiscovery() {}
}

public class GCKCredentialsData: NSObject {
    public init(credentials: String?, type: String?) {}
}

public class GCKCastContext: NSObject {
    public static func sharedInstance() -> GCKCastContext { GCKCastContext() }
    public var sessionManager = GCKSessionManager()
    public var discoveryManager = GCKDiscoveryManager()
    public var castState: GCKCastState = .noDevicesAvailable
    public func setLaunch(_ data: GCKCredentialsData) {}
    public func presentCastDialog() {}
}
