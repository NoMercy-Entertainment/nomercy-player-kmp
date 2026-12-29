// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

import XCTest
import NoMercyMusicPlayer

// What the framework declares, against what the ecosystem documents.
//
// The JVM gate asks the classes by reflection and Kotlin/Native has none, so the
// framework hands its catalogues over as values and this compares them to the
// same vendored contract the Kotlin side reads. Without it the Apple half of
// this library is checked by nothing at all: every Swift view compiles against
// whatever the framework happens to export, and a missing event is a binding
// that silently never fires.
final class ContractSurfaceTests: XCTestCase {

    private struct Contract: Decodable {
        struct Event: Decodable {
            let name: String
            let map: String
        }
        let version: String
        let events: [Event]
        let errors: [String]
    }

    // Codes the pinned contract does not name; the video package and the Kotlin
    // gate waive the same codes.
    private let nativeOnlyCodes: Set<String> = [
        "core:stream/no-video-track",
        // The web needs no context to start: a page is its own context. Android does.
        "core:state/platform-context-missing",
        // Web to do: a preload that fails is told there only as `preload:error`.
        "core:media/preload-failed",
        // Web raises it too. The pinned contract does not name it yet.
        "core:media/decode-skip",
    ]

    private func contract() throws -> Contract {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: "contract", withExtension: "json"),
            "the contract is not in the test bundle — check Package.swift resources"
        )
        return try JSONDecoder().decode(Contract.self, from: Data(contentsOf: url))
    }

    func testTheFrameworkAndTheFixtureDescribeTheSameContract() throws {
        // Two files that drifted apart independently would each look right.
        XCTAssertEqual(ContractSurfaceExport.shared.contractVersion, try contract().version)
    }

    func testEveryDocumentedEventIsDeclaredByTheFramework() throws {
        // Base events only, taken from the contract's own tag. The contract
        // carries the video and music maps too, and core declaring one of those
        // would be core doing a library's job.
        //
        // Tagged by the fixture rather than by a list here: the first draft
        // filtered against the framework's own names, which made this assertion
        // "everything declared is declared" and true no matter what was missing.
        let documented = Set(try contract().events.filter { $0.map == "base" }.map(\.name))
        let declared = Set(ContractSurfaceExport.shared.eventNames)

        let missing = documented.subtracting(declared)

        XCTAssertTrue(missing.isEmpty, "declared by nothing in the framework: \(missing.sorted())")
    }

    func testTheFrameworkInventsNoEventTheEcosystemDoesNotKnow() throws {
        // The direction that matters more. A consumer subscribing to an event
        // no other client emits has written code that will never run, and the
        // compiler is happy either way.
        let documented = Set(try contract().events.map(\.name))
        let stray = Set(ContractSurfaceExport.shared.eventNames).subtracting(documented)

        XCTAssertTrue(stray.isEmpty, "the framework declares events the contract does not: \(stray.sorted())")
    }

    func testTheFrameworkInventsNoErrorCode() throws {
        let documented = Set(try contract().errors)
        let stray = Set(ContractSurfaceExport.shared.errorCodes)
            .subtracting(documented)
            .subtracting(nativeOnlyCodes)

        XCTAssertTrue(stray.isEmpty, "error codes no other client recognises: \(stray.sorted())")
    }

    func testEveryWaivedCodeIsStillOneTheFrameworkRaises() {
        let declared = Set(ContractSurfaceExport.shared.errorCodes)
        let orphaned = nativeOnlyCodes.subtracting(declared)

        XCTAssertTrue(orphaned.isEmpty, "waived and then never raised — delete these: \(orphaned.sorted())")
    }

    func testTheCatalogueIsActuallyPopulated() {
        // A comparison against an empty set passes forever. This is the
        // assertion that says the export reached Swift at all.
        XCTAssertGreaterThan(ContractSurfaceExport.shared.eventNames.count, 50)
        XCTAssertGreaterThan(ContractSurfaceExport.shared.errorCodes.count, 20)
    }
}
