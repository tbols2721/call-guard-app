import CallKit
import RuleCore

final class CallDirectoryProvider: CXCallDirectoryProvider {
    override func beginRequest(with context: CXCallDirectoryExtensionContext) {
        // Always replace the entire list on incremental requests. Invalid/unavailable
        // snapshots yield no new blocks, rather than partially applying data.
        if context.isIncremental { context.removeAllBlockingEntries() }
        let numbers = (try? RuleStore.shared().read().blockedCallNumbers) ?? []
        for number in numbers {
            context.addBlockingEntry(withNextSequentialPhoneNumber: number)
        }
        context.completeRequest(completionHandler: nil)
    }
}
