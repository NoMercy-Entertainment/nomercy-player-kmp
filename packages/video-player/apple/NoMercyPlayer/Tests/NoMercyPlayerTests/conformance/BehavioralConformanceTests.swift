// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

import Foundation
import XCTest
import NoMercyVideoPlayer
import NoMercyPlayerTesting

// The shared test fake, used from the compiled Apple binary.
//
// Kotlin/Native compiles separately from the JVM, so what holds there is not
// proof about Swift. It drives the same fake the Kotlin suites use, from the
// published testing artifact: a stand-in written in Swift would drift from it.
final class BehavioralConformanceTests: XCTestCase {

    func testTheSharedFakeReachedSwift() {
        // The reason this file can exist. Without the testing framework the only
        // way to drive a player here is a second fake, and two stand-ins for one
        // interface are two answers to what the engine does.
        let backend = FakeMediaBackend()

        backend.currentTime(seconds: 42)

        XCTAssertEqual(backend.seekedTo.compactMap { ($0 as? NSNumber)?.doubleValue }, [42])
    }

    func testTheFakeConfirmsPlayOnItsEventStreamHereToo() async throws {
        // The same assertion the Kotlin suite makes about the same object. If
        // the Native build of the fake behaved differently, every scenario run
        // on this platform would be measuring something else.
        let backend = FakeMediaBackend()
        var seen: [String] = []
        backend.on(event: "play") { _ in seen.append("play") }
        backend.on(event: "playing") { _ in seen.append("playing") }

        try await backend.play()

        XCTAssertEqual(seen, ["play", "playing"])
    }
}
