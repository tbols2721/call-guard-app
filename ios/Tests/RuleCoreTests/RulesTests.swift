import Foundation
import XCTest
@testable import RuleCore

final class RulesTests: XCTestCase {
    func testOfflineReleaseHistory() {
        XCTAssertTrue(ReleaseHistory.text.contains("Version " + ReleaseHistory.version))
        XCTAssertTrue(ReleaseHistory.text.contains("build " + String(ReleaseHistory.build)))
        XCTAssertTrue(ReleaseHistory.text.contains("No signed iPhone package"))
    }
    private func rule(_ number: String, calls: Bool = true, messages: Bool = false) throws -> Rule {
        Rule(number: try PhoneNumber(number), blockCalls: calls, filterMessages: messages)
    }

    func testStrictInternationalSyntax() throws {
        for valid in ["+12025550100", "+442079460000", "+12345678", "+123456789012345"] {
            XCTAssertEqual(try PhoneNumber(valid).value, valid)
        }
        for invalid in ["", "+", "2025550100", "+02025550100", "+12025550100 ", "+1 2025550100",
                        "+1-202-555-0100", "+1202555*", "+１２３４５６７８", "+1234567", "+1234567890123456"] {
            XCTAssertThrowsError(try PhoneNumber(invalid))
        }
    }
    func testNumericSortingAndSeparateActions() throws {
        let snapshot = try Snapshot(rules: [
            rule("+442079460000"), rule("+12025550100", messages: true), rule("+12025550101", calls: false, messages: true)
        ])
        XCTAssertEqual(snapshot.blockedCallNumbers, [12025550100, 442079460000])
        XCTAssertTrue(snapshot.filters(sender: "+12025550101"))
        XCTAssertFalse(snapshot.filters(sender: "+442079460000"))
    }
    func testExactMatchAndUnrecognizedSenderFailOpen() throws {
        let snapshot = try Snapshot(rules: [rule("+12025550100", messages: true)])
        for sender in [nil, "", "2025550100", "12025550100", "+12025550101", "BANK", "12345", "+1 2025550100"] as [String?] {
            XCTAssertFalse(snapshot.filters(sender: sender))
        }
        XCTAssertTrue(snapshot.filters(sender: "+12025550100"))
    }
    func testRejectDuplicatesAndNoOpRules() throws {
        XCTAssertThrowsError(try Snapshot(rules: [rule("+12025550100"), rule("+12025550100", messages:true)]))
        XCTAssertThrowsError(try Snapshot(rules: [rule("+12025550100", calls:false)]))
    }
    func testReplaceRemoveAndRoundtrip() throws {
        let first = try rule("+12025550100")
        let original = try Snapshot(rules: [first])
        let replacement = try original.replacing(rule("+12025550100", calls: false, messages:true))
        XCTAssertTrue(replacement.blockedCallNumbers.isEmpty)
        XCTAssertTrue(replacement.filters(sender: "+12025550100"))
        XCTAssertEqual(try Snapshot.validated(JSONEncoder().encode(replacement)), replacement)
        XCTAssertTrue(try replacement.removing(first.number).rules.isEmpty)
    }
    func testCorruptionRejectedAsWhole() throws {
        let invalid = [
            #"{"version":2,"rules":[]}"#,
            #"{"version":1,"rules":[{"number":"+12025550100","blockCalls":true,"filterMessages":true},{"number":"BAD","blockCalls":true,"filterMessages":false}]}"#,
            #"{"version":1,"rules":[{"number":"+12025550100","blockCalls":true,"filterMessages":true},{"number":"+12025550100","blockCalls":false,"filterMessages":true}]}"#,
            #"{"version":1,"rules":[{"number":"+12025550100","blockCalls":false,"filterMessages":false}]}"#,
            "{"
        ]
        for text in invalid { XCTAssertThrowsError(try Snapshot.validated(Data(text.utf8))) }
        XCTAssertThrowsError(try Snapshot.validated(Data(repeating: 0, count: Snapshot.maximumBytes+1)))
    }
    func testAtomicStoreAndMissingSnapshot() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = RuleStore(url: directory.appendingPathComponent("rules.json"))
        XCTAssertTrue(try store.read().rules.isEmpty)
        let expected = try Snapshot(rules: [rule("+12025550100", messages:true)])
        try store.write(expected)
        XCTAssertEqual(try store.read(), expected)
        try Data("corrupt".utf8).write(to: store.url)
        XCTAssertThrowsError(try store.read())
        // An explicit replacement is possible; read failure itself never writes.
        XCTAssertEqual(try Data(contentsOf: store.url), Data("corrupt".utf8))
    }
}
