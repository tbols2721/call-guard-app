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
    @Published private(set) var callEnabled: Bool?
    @Published private(set) var checkingCalls = false
    private var statusGeneration = 0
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
        statusGeneration += 1
        let generation = statusGeneration
        callEnabled = nil
        checkingCalls = false
        guard let id = directoryIdentifier else { calls = "Call Directory configuration unavailable."; return }
        checkingCalls = true
        calls = "Checking Call Directory status…"
        CXCallDirectoryManager.sharedInstance.getEnabledStatusForExtension(withIdentifier: id) { status, error in
            Task { @MainActor in
                guard self.statusGeneration == generation else { return }
                self.checkingCalls = false
                if error != nil { self.calls = "Cannot verify Call Directory status."; return }
                switch status {
                case .enabled:
                    self.callEnabled = true
                    self.calls = "Call Directory enabled by iOS. Reload after rule changes."
                case .disabled:
                    self.callEnabled = false
                    self.calls = "Call blocking is off. Enable Call Guard in Settings."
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

    func remove(number: PhoneNumber) {
        do {
            guard let snapshot, snapshot.rules.contains(where: { $0.number == number }) else {
                throw RuleError.unavailable
            }
            let next = try Snapshot(rules: snapshot.rules.filter { $0.number != number })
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

private struct RuleDraft: Identifiable {
    let id = UUID()
    var number = ""
    var block = true
    var filter = false
    var editing = false

    init() {}
    init(_ rule: Rule) {
        number = rule.number.value
        block = rule.blockCalls
        filter = rule.filterMessages
        editing = true
    }
}

private struct RuleEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var draft: RuleDraft
    @State private var error = false
    let existing: Set<String>
    let save: (String, Bool, Bool) -> Bool

    init(draft: RuleDraft, existing: Set<String>, save: @escaping (String, Bool, Bool) -> Bool) {
        _draft = State(initialValue: draft)
        self.existing = existing
        self.save = save
    }
    private var duplicate: Bool { !draft.editing && existing.contains(draft.number) }

    var body: some View {
        NavigationStack {
            Form {
                Section("Exact international number") {
                    TextField("+12025550100", text: $draft.number)
                        .keyboardType(.phonePad).textContentType(.telephoneNumber)
                        .autocorrectionDisabled().disabled(draft.editing)
                    Text("Use + and 8–15 ASCII digits. No local formats, spaces or wildcard matching.")
                        .font(.footnote)
                    if duplicate {
                        Text("This number already has a rule. Open that rule to change it.")
                            .font(.footnote).foregroundStyle(.orange)
                    }
                }
                Section("Protection") {
                    Toggle("Block incoming calls", isOn: $draft.block)
                    Toggle("Filter eligible SMS/MMS to Junk", isOn: $draft.filter)
                    Text("Call Directory requires a rule reload. Messages filtering only applies to eligible unknown senders when enabled in iOS.")
                        .font(.footnote)
                }
                if error {
                    Section { Text("Unable to save. Check exact number syntax and local storage.")
                        .foregroundStyle(.red) }
                }
            }
            .navigationTitle(draft.editing ? "Edit rule" : "New rule")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        if save(draft.number, draft.block, draft.filter) { dismiss() }
                        else { error = true }
                    }.disabled(duplicate || (!draft.block && !draft.filter) || draft.number.isEmpty)
                }
            }
        }
    }
}

struct RulesView: View {
    @StateObject private var model = RulesModel()
    @Environment(\.scenePhase) private var scene
    @State private var search = ""
    @State private var draft: RuleDraft?
    @State private var removeNumber: PhoneNumber?
    @State private var showLimits = false

    private var filteredRules: [Rule] {
        (model.snapshot?.rules ?? []).filter {
            search.isEmpty || $0.number.value.localizedCaseInsensitiveContains(search)
        }
    }

    private func card<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10, content: content)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16)
            .background(Color(uiColor: .secondarySystemGroupedBackground),
                        in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(Color.secondary.opacity(0.16)))
    }

    private func fullButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).frame(maxWidth: .infinity, minHeight: 48, alignment: .center)
        }.buttonStyle(.bordered)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("Your protection").font(.headline).accessibilityAddTraits(.isHeader)
                    card {
                        Label(model.checkingCalls ? "Checking call status…" : model.callEnabled == true ? "Call Directory enabled" :
                                model.callEnabled == false ? "Call protection off" : "Call status unknown",
                              systemImage: model.callEnabled == true ? "shield.checkered" : "shield")
                            .font(.title3.weight(.semibold))
                        Text(model.calls)
                        Text(model.reload).font(.footnote).foregroundStyle(.secondary)
                        fullButton("Open Call Blocking Settings") { model.openCallSettings() }
                        fullButton("Reload call rules") { model.reloadCalls() }
                            .disabled(model.snapshot == nil || model.busy)
                    }
                    card {
                        Label("Messages · status unknown", systemImage: "message")
                            .font(.headline)
                        Text("This app cannot verify the Messages filter setting. Select Call Guard in iOS Messages → Unknown & Spam / Text Message Filtering (names vary).").font(.subheadline)
                        Text("Only eligible unknown-sender SMS/MMS may be classified as Junk.").font(.footnote).foregroundStyle(.secondary)
                    }
                    card {
                        Text(model.storage).font(.subheadline)
                        fullButton("Refresh status") { model.refresh() }
                    }
                    Text("Your rules").font(.headline).accessibilityAddTraits(.isHeader)
                    Button { draft = RuleDraft() } label: {
                        Label("Add number", systemImage: "plus")
                            .frame(maxWidth: .infinity, minHeight: 48)
                    }.buttonStyle(.borderedProminent)
                        .disabled(model.snapshot == nil || model.busy)
                    TextField("Search saved numbers", text: $search)
                        .textFieldStyle(.roundedBorder)
                        .keyboardType(.phonePad)
                        .frame(minHeight: 48)
                        .accessibilityLabel("Search saved numbers")
                    ForEach(filteredRules) { rule in
                        card {
                            Text(rule.number.value).font(.title3.monospacedDigit())
                            Text([rule.blockCalls ? "Saved incoming call block" : nil,
                                  rule.filterMessages ? "Saved eligible SMS/MMS filter" : nil]
                                .compactMap { $0 }.joined(separator: " · "))
                                .font(.subheadline).foregroundStyle(.secondary)
                            fullButton("Edit rule") { draft = RuleDraft(rule) }
                                .accessibilityLabel("Edit rule for " + rule.number.value)
                                .disabled(model.busy)
                            Button(role: .destructive) { removeNumber = rule.number } label: {
                                Text("Remove rule").frame(maxWidth: .infinity, minHeight: 48)
                            }.buttonStyle(.bordered)
                                .accessibilityLabel("Remove rule for " + rule.number.value)
                                .disabled(model.busy)
                        }
                    }
                    if model.snapshot != nil && filteredRules.isEmpty {
                        Text(search.isEmpty ? "No rules yet." : "No matching rules.")
                            .foregroundStyle(.secondary)
                    }
                    Text("Activity & privacy").font(.headline).accessibilityAddTraits(.isHeader)
                    card {
                        Text("Rules stay on this iPhone.").font(.headline)
                        Text("There is no call log, message history, private inbox, account, contact permission, analytics or network service in the iPhone companion.")
                            .font(.subheadline)
                        NavigationLink {
                            ScrollView {
                                Text(ReleaseHistory.text)
                                    .font(.body)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(16)
                            }
                            .navigationTitle("What's new")
                        } label: {
                            Label("What's new", systemImage: "info.circle")
                                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                        }
                        DisclosureGroup("Platform limits", isExpanded: $showLimits) {
                            Text("No outgoing call or text blocking, known-contact SMS filtering, iMessage or universal RCS filtering. Call Guard does not replace Phone or Messages.")
                                .font(.footnote).padding(.top, 8)
                        }.frame(minHeight: 48)
                    }
                }
                .padding(16)
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("Call Guard")
            .sheet(item: $draft) { value in
                RuleEditor(draft: value,
                           existing: Set((model.snapshot?.rules ?? []).map { $0.number.value }),
                           save: { number, block, filter in model.save(raw: number, block: block, filter: filter) })
            }
            .confirmationDialog("Remove local rule?", isPresented: Binding(
                get: { removeNumber != nil },
                set: { if !$0 { removeNumber = nil } }
            ), titleVisibility: .visible) {
                Button("Remove", role: .destructive) {
                    if let number = removeNumber { model.remove(number: number) }
                    removeNumber = nil
                }
                Button("Cancel", role: .cancel) { removeNumber = nil }
            } message: {
                Text("The local rule is removed. Reload call rules to update the iOS Call Directory; the previous system list may remain until reload succeeds.")
            }
            .task { model.refresh() }
            .onChange(of: scene) { _, phase in
                if phase == .active { model.refresh() }
                if phase == .background {
                    draft = nil
                    removeNumber = nil
                    search = ""
                }
            }
            .alert("Call Guard", isPresented: Binding(get: { model.notice != nil }, set: { if !$0 { model.notice = nil } })) {
                Button("OK", role: .cancel) { model.notice = nil }
            } message: { Text(model.notice ?? "") }
        }
        .tint(Color(uiColor: .systemTeal))
        .overlay {
            if scene != .active {
                Color(uiColor: .systemBackground).ignoresSafeArea()
                    .overlay(Text("Call Guard").font(.title2.weight(.semibold)))
                    .accessibilityHidden(true)
            }
        }
    }
}
