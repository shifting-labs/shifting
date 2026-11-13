/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import SwiftUI

struct PairingView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var code = ""
  @State private var phoneName = "iPhone"
  @State private var selectedMacID: UUID?
  @State private var pairingOperation: Task<Void, Never>?
  @State private var searched = false
  @FocusState private var codeFocused: Bool

  var body: some View {
    Form {
      Section {
        Label("Connect your Macs", systemImage: "laptopcomputer.and.iphone").font(.headline)
        Text("On your Mac, open ByteQuay Settings → Personal → iPhone access. Enable access, then create a six-digit code. Use the same iCloud account on both devices.")
      }
      if !sync.isEnabled || store.isPreview {
        Section {
          Text(store.isPreview ? "Exit the sample preview to pair a real Mac." : "iCloud pairing is not available in this build.")
            .foregroundStyle(.secondary)
        }
      } else {
        Section {
          if sync.pairingMacs.isEmpty {
            if sync.isDiscoveringMacs || !searched {
              Text(sync.isDiscoveringMacs ? "Finding your Macs…" : "Create a code on your Mac, then refresh this list.")
                .foregroundStyle(.secondary)
            } else {
              // Request pairing needs a Mac to send to, so say why none is listed.
              Text("No Mac has a code waiting in this iPhone's iCloud account. Create a code on your Mac, wait a few seconds, then refresh. "
                + "If the Mac says it can't connect to iCloud or that pairing could not continue, fix that first. Both devices must use the same Apple ID.")
                .foregroundStyle(.secondary)
            }
          } else {
            Picker("Mac", selection: $selectedMacID) {
              ForEach(sync.pairingMacs) { mac in
                Text(mac.name).tag(Optional(mac.id))
              }
            }
            .accessibilityIdentifier("pairingMac")
            .disabled(sync.isPairing)
          }
          Button(sync.isDiscoveringMacs ? "Finding Macs…" : "Refresh Macs") {
            pairingOperation = Task {
              await sync.discoverPairingMacs(store: store)
              searched = true
            }
          }
          .disabled(sync.isDiscoveringMacs || sync.isPairing)
          if sync.pairingDiscoveryIncomplete {
            Text("Some Macs may not be listed yet. Refresh to continue searching.")
              .font(.footnote).foregroundStyle(.secondary)
          }
          TextField("Name for this iPhone", text: $phoneName)
            .textContentType(.nickname)
            .disabled(sync.isPairing)
          TextField("Six-digit code", text: $code)
            .font(.title2.monospacedDigit())
            .keyboardType(.numberPad)
            .focused($codeFocused)
            .disabled(sync.isPairing)
            .textContentType(.oneTimeCode)
            .accessibilityLabel("Six-digit pairing code")
            .privacySensitive()
            .accessibilityIdentifier("pairingCode")
            .onChange(of: code) { _, value in
              code = String(value.filter { "0123456789".contains($0) }.prefix(6))
            }
          Button {
            guard let selectedMacID else { return }
            codeFocused = false
            pairingOperation = Task {
              if await sync.pair(code: code, macID: selectedMacID, phoneName: phoneName, store: store) {
                code = ""
                await sync.refresh(store: store)
              }
            }
          } label: {
            HStack {
              Text("Request pairing")
              if sync.isPairing {
                ProgressView()
              }
            }
          }
          .disabled(code.count != 6 || selectedMacID == nil || sync.isPairing || sync.isDiscoveringMacs)
          .accessibilityIdentifier("requestPairing")
        } header: {
          Text("Code from your Mac")
        } footer: {
          Text("Codes expire after five minutes. Approve the popup on your Mac to finish connecting this iPhone.")
        }
      }
      if !store.isPreview {
        ForEach(sync.accountVerified ? sync.pending : []) { entry in
          Section(entry.macName) {
            Label(entry.submitted ? "Waiting for Mac approval" : "Delivery not confirmed", systemImage: "clock")
            Text("Approve this iPhone in ByteQuay’s iPhone access settings on your Mac.")
              .font(.footnote).foregroundStyle(.secondary)
            DisclosureGroup("Connection details") {
              LabeledContent("iPhone fingerprint", value: entry.fingerprint)
                .font(.subheadline.monospaced())
            }
            if entry.expiresAt > .now {
              Text("Invitation expires \(entry.expiresAt.formatted(.relative(presentation: .numeric)))")
                .font(.footnote).foregroundStyle(.secondary)
              if !entry.submitted {
                Button("Retry same request") { Task { await sync.retry(entry, store: store) } }
                  .disabled(sync.isPairing)
              }
            } else {
              Text("The invitation expired. Refresh once to check for a grant already approved on your Mac, or create a new invitation.")
                .foregroundStyle(.secondary)
              Button("Dismiss expired request") { sync.dismissExpired(entry.id) }
            }
          }
        }
        if let message = sync.message {
          Section { Text(message).font(.footnote).foregroundStyle(.secondary) }
        }
        if sync.hasLinks {
          Section {
            Button("Refresh pairing and status") { Task { await sync.refresh(store: store) } }
              .disabled(sync.isRefreshing || sync.isPairing)
            ForEach(sync.accountVerified ? sync.paired : []) { entry in
              NavigationLink { PairedMacDetailView(macID: entry.id) } label: {
                Label(entry.grant.macName, systemImage: entry.grant.status != .active ? "xmark.circle" : entry.unconfirmedSince == nil ? "checkmark.circle" : "exclamationmark.circle")
              }
            }
          }
        }
      }
    }
    .navigationTitle("Pair a Mac")
    .navigationBarTitleDisplayMode(.inline)
    .toolbar {
      ToolbarItemGroup(placement: .keyboard) {
        Spacer()
        Button("Done") { codeFocused = false }
      }
    }
    .task {
      await sync.discoverPairingMacs(store: store)
      searched = true
    }
    .onChange(of: sync.pairingMacs.map(\.id), initial: true) { _, ids in
      if selectedMacID == nil || !ids.contains(where: { $0 == selectedMacID }) {
        selectedMacID = ids.first
      }
    }
    .onDisappear {
      code = ""
      pairingOperation?.cancel()
      pairingOperation = nil
    }
  }
}

struct PairedMacDetailView: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @Environment(\.dismiss) private var dismiss
  let macID: UUID
  @State private var confirmForget = false

  var body: some View {
    List {
      if sync.accountVerified, let entry = sync.paired.first(where: { $0.id == macID }) {
        Section {
          Label(entry.grant.macName, systemImage: "desktopcomputer").font(.headline)
          LabeledContent("Pairing", value: entry.statusText)
          if entry.unconfirmedSince != nil {
            Text("This Mac isn't confirming the pairing. If its iPhone access settings don't list this iPhone, forget it here and pair again.")
              .font(.footnote).foregroundStyle(.orange)
          }
          if let snapshot = sync.snapshots[macID] {
            LabeledContent("Last received", value: Date(timeIntervalSince1970: Double(snapshot.publishedAt) / 1000).formatted(.relative(presentation: .numeric)))
            LabeledContent("Task cards", value: "\(snapshot.snapshot.tasks.count)")
            if snapshot.snapshot.truncated {
              Text("Some task cards were omitted to keep the phone copy small. Your Mac keeps the full view.")
                .font(.footnote).foregroundStyle(.secondary)
            }
          } else {
            Text(entry.grant.status == .active ? "Waiting for current task status from this Mac." : "Cached work from this Mac has been cleared.")
              .foregroundStyle(.secondary)
          }
          Text("Last contact does not guarantee that the Mac is awake. ByteQuay must be running to publish updates.")
            .font(.footnote).foregroundStyle(.secondary)
        }
        Section {
          Button("Refresh status") { Task { await sync.refresh(store: store) } }
            .disabled(sync.isRefreshing || sync.isPairing)
          Button("Forget on this iPhone", role: .destructive) { confirmForget = true }
        } footer: {
          Text("To revoke this iPhone's access, remove it in ByteQuay Settings → Personal → iPhone access on your Mac.")
        }
      } else {
        ContentUnavailableView("Mac no longer paired", systemImage: "desktopcomputer")
      }
      if let message = sync.message {
        Section { Text(message).font(.footnote).foregroundStyle(.secondary) }
      }
    }
    .navigationTitle("Mac")
    .navigationBarTitleDisplayMode(.inline)
    .confirmationDialog("Forget this Mac on this iPhone?", isPresented: $confirmForget, titleVisibility: .visible) {
      Button("Forget Mac", role: .destructive) {
        sync.forget(macID, store: store)
        dismiss()
      }
    } message: {
      Text("This clears this iPhone's local view. Revoke the grant on your Mac to withdraw its permission as well.")
    }
  }
}
