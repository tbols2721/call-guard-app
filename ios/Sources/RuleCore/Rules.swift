import Foundation

public enum RuleError: Error {
    case invalidNumber, invalidSnapshot, tooManyRules, unavailable
}

/// Exact international-number syntax, not a claim that the number is allocated.
/// No country inference, punctuation removal, Unicode digit folding or suffix match.
public struct PhoneNumber: Codable, Hashable, Comparable {
    public let value: String
    public init(_ value: String) throws {
        let bytes = Array(value.utf8)
        guard (9...16).contains(bytes.count), bytes.first == 43,
            (49...57).contains(bytes[1]),
            bytes.dropFirst().allSatisfy({ (48...57).contains($0) }) else {
            throw RuleError.invalidNumber
        }
        self.value = value
    }
    public var callKitNumber: Int64 { Int64(value.dropFirst())! }
    public static func < (lhs: Self, rhs: Self) -> Bool {
        lhs.callKitNumber < rhs.callKitNumber
    }
    public init(from decoder: Decoder) throws {
        try self.init(decoder.singleValueContainer().decode(String.self))
    }
    public func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(value)
    }
}

public struct Rule: Codable, Hashable, Identifiable {
    public let number: PhoneNumber
    public let blockCalls: Bool
    public let filterMessages: Bool
    public var id: PhoneNumber { number }
    public init(number: PhoneNumber, blockCalls: Bool, filterMessages: Bool) {
        self.number = number
        self.blockCalls = blockCalls
        self.filterMessages = filterMessages
    }
}

public struct Snapshot: Codable, Equatable {
    public static let maximumRules = 10_000
    public static let maximumBytes = 1_000_000
    public let version: Int
    public let rules: [Rule]
    public init(rules: [Rule] = []) throws {
        guard rules.count <= Self.maximumRules else { throw RuleError.tooManyRules }
        guard Set(rules.map(\.number)).count == rules.count,
            rules.allSatisfy({ $0.blockCalls || $0.filterMessages }) else {
            throw RuleError.invalidSnapshot
        }
        version = 1
        self.rules = rules.sorted { $0.number < $1.number }
    }
    public init(from decoder: Decoder) throws {
        let box = try decoder.container(keyedBy: CodingKeys.self)
        guard try box.decode(Int.self, forKey: .version) == 1 else { throw RuleError.invalidSnapshot }
        try self.init(rules: box.decode([Rule].self, forKey: .rules))
    }
    public var blockedCallNumbers: [Int64] {
        rules.filter(\.blockCalls).map { $0.number.callKitNumber }
    }
    /// IdentityLookup only queries OS-selected unknown senders. Never inspect the body.
    public func filters(sender: String?) -> Bool {
        guard let sender, let number = try? PhoneNumber(sender) else { return false }
        return rules.contains { $0.number == number && $0.filterMessages }
    }
    public func replacing(_ rule: Rule) throws -> Self {
        try Self(rules: rules.filter { $0.number != rule.number } + [rule])
    }
    public func removing(_ number: PhoneNumber) throws -> Self {
        try Self(rules: rules.filter { $0.number != number })
    }
    public static func validated(_ data: Data) throws -> Self {
        guard data.count <= maximumBytes else { throw RuleError.invalidSnapshot }
        return try JSONDecoder().decode(Self.self, from: data)
    }
}

public struct RuleStore {
    public let url: URL
    public init(url: URL) { self.url = url }
    public static func shared(bundle: Bundle = .main) throws -> Self {
        guard let group = bundle.object(forInfoDictionaryKey: "CallGuardAppGroup") as? String,
            group.hasPrefix("group."), !group.contains("$("),
            let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
        else { throw RuleError.unavailable }
        return Self(url: directory.appendingPathComponent("rules-v1.json", isDirectory: false))
    }
    /// Missing file means no rules. Corruption/read failures throw; do not overwrite silently.
    public func read() throws -> Snapshot {
        do {
            // Bounded read; a malformed or oversized file cannot partially activate rules.
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            let data = try handle.read(upToCount: Snapshot.maximumBytes + 1) ?? Data()
            return try Snapshot.validated(data)
        } catch let error as NSError where error.domain == NSCocoaErrorDomain
            && [NSFileNoSuchFileError, NSFileReadNoSuchFileError].contains(error.code) {
            return try Snapshot()
        }
    }
    /// Containing app only. Message Filter extension never writes to shared storage.
    public func write(_ snapshot: Snapshot) throws {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let data = try encoder.encode(snapshot)
        _ = try Snapshot.validated(data)
        #if os(iOS)
        try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        #else
        try data.write(to: url, options: [.atomic])
        #endif
    }
}
