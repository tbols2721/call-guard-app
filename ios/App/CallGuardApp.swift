import SwiftUI
import CallKit
import RuleCore

@main
struct CallGuardApp: App {
    var body: some Scene {
        WindowGroup { RulesView() }
    }
}

@MainActor
final class RulesModel: ObservableObject {
    @Published private(set) var snapshot: Snapshot?
    @Published private(set) var storage = "Checking local rule storage…"
    @Published private(set) var calls = "Call blocking status unknown."
    @Published private(set) var reload = "Reload call rules after every edit."
    @Published private(set) var busy = false
    @Published var notice: String?
    private var directoryIdentifier: String? {
        Bundle.main.object(forInfoDictionaryKey: "CallGuardDirectoryIdentifier") as? String
    }

    func refresh() {
        do {
            snapshot = try RuleStore.shared().read()
            storage = "Local rules available. No message content is stored."
        } catch {
            snapshot = nil
            storage = "Local rules unavailable. Check App Group setup or unlock the device. No changes saved."
        }
        checkCalls()
    }

    func checkCalls() {
        guard let id = directoryIdentifier else { calls = "Call Directory configuration unavailable."; return }
        CXCallDirectoryManager.sharedInstance.getEnabledStatusForExtension(withIdentifier: id) { status, error in
            Task { @MainActor in
                if error != nil { self.calls = "Cannot verify Call Directory status."; return }
                switch status {
                case .enabled: self.calls = "Call Directory enabled by iOS; reload rules to apply changes."
                case .disabled: self.calls = "Call blocking is off. Enable Call Guard in Settings."
                default: self.calls = "Call Directory status unknown."
                }
            }
        }
    }

    func save(raw: String, block: Bool, filter: Bool) -> Bool {
        do {
            guard let snapshot else { throw RuleError.unavailable }
            let rule = Rule(number: try PhoneNumber(raw), blockCalls: block, filterMessages: filter)
            try persist(snapshot.replacing(rule))
            return true
        } catch {
            notice = "Unable to save. Enter + followed by 8–15 ASCII digits, choose an action, and check local storage."
            return false
        }
    }

    func remove(at offsets: IndexSet) {
        do {
            guard let snapshot else { throw RuleError.unavailable }
            let numbers = offsets.map { snapshot.rules[$0].number }
            let next = try Snapshot(rules: snapshot.rules.filter { !numbers.contains($0.number) })
            try persist(next)
        } catch { notice = "Rule removal failed. Existing rules were not changed." }
    }

    private func persist(_ next: Snapshot) throws {
        try RuleStore.shared().write(next)
        snapshot = next
        reload = "Rules saved locally. Reload calls to update the system directory."
    }

    func openCallSettings() {
        CXCallDirectoryManager.sharedInstance.openSettings { error in
            Task { @MainActor in
                if error != nil { self.notice = "Open Settings manually: Phone → Call Blocking & Identification." }
            }
        }
    }

    func reloadCalls() {
        guard !busy, let id = directoryIdentifier else { return }
        do { _ = try RuleStore.shared().read() } catch {
            reload = "Reload not requested: local rules unavailable. Previous system rules may remain."
            return
        }
        busy = true
        reload = "Waiting for iOS to reload…"
        CXCallDirectoryManager.sharedInstance.reloadExtension(withIdentifier: id) { error in
            Task { @MainActor in
                self.busy = false
                self.reload = error == nil
                    ? "iOS reports reload completed. This is not a live-call test."
                    : "Reload failed. Previous system rules may remain; check Settings and retry."
                self.checkCalls()
            }
        }
    }
}

struct RulesView: View {
    @StateObject private var model = RulesModel()
    @Environment(\.scenePhase) private var scene
    @State private var number = ""
    @State private var block = true
    @State private var filter = false

    var body: some View {
        NavigationStack {
            Form {
                Section("Protection status") {
                    Text(model.calls)
                    Text(model.reload).foregroundStyle(.secondary)
                    Button("Open Call Blocking Settings") { model.openCallSettings() }
                    Button("Reload call rules") { model.reloadCalls() }.disabled(model.snapshot == nil || model.busy)
                    Text("Message filtering status cannot be verified by this app. In Settings → Apps → Messages → Unknown & Spam (names vary by iOS), select Call Guard as the SMS filter. Only eligible unknown-sender SMS/MMS are classified.").font(.footnote)
                    Text(model.storage).font(.footnote)
                    Button("Refresh status") { model.refresh() }
                }
                Section("Add or replace an exact rule") {
                    TextField("+12025550100", text: $number)
                        .keyboardType(.phonePad).textContentType(.telephoneNumber)
                        .autocorrectionDisabled()
                    Toggle("Block incoming calls", isOn: $block)
                    Toggle("Filter eligible SMS/MMS to Junk", isOn: $filter)
                    Button("Save rule") {
                        if model.save(raw: number, block: block, filter: filter) { number = "" }
                    }.disabled(model.snapshot == nil || model.busy || (!block && !filter))
                    Text("Use + and 8–15 digits, including country code. No spaces, punctuation, local numbers or wildcards.").font(.footnote)
                }
                Section("Saved local rules") {
                    ForEach(model.snapshot?.rules ?? []) { rule in
                        VStack(alignment: .leading) {
                            Text(rule.number.value).font(.body.monospacedDigit())
                            Text([rule.blockCalls ? "Incoming calls" : nil,
                                  rule.filterMessages ? "Eligible SMS/MMS" : nil].compactMap { $0 }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }.onDelete(perform: model.remove)
                    if model.snapshot?.rules.isEmpty == true { Text("No rules").foregroundStyle(.secondary) }
                }.disabled(model.busy)
                Section("Limits") {
                    Text("No outgoing blocking, iMessage or universal RCS filtering. No contacts, inbox, network calls or message-body processing. Call Guard does not replace Phone or Messages.")
                }
            }
            .navigationTitle("Call Guard")
            .toolbar { EditButton().disabled(model.busy) }
            .task { model.refresh() }
            .onChange(of: scene) { _, phase in if phase == .active { model.refresh() } }
            .alert("Call Guard", isPresented: Binding(get: { model.notice != nil }, set: { if !$0 { model.notice = nil } })) {
                Button("OK", role: .cancel) { model.notice = nil }
            } message: { Text(model.notice ?? "") }
        }
    }
}
