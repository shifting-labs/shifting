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

struct CloudConnectionSection: View {
  @Environment(AppStore.self) private var store
  @Environment(CloudConnectionService.self) private var connection

  var body: some View {
    Section("iCloud connection") {
      if store.isPreview {
        Label("Sample preview", systemImage: "eye")
        Text("Exit preview to check your iCloud connection. Sample data is never uploaded.")
          .font(.footnote).foregroundStyle(.secondary)
      } else {
        status
        Button {
          Task { await connection.check() }
        } label: {
          HStack {
            Text("Check iCloud connection")
            Spacer()
            if connection.isChecking {
              ProgressView()
            }
          }
          .frame(minHeight: 44)
        }
        .disabled(connection.isChecking || !connection.isEnabled)
        .accessibilityIdentifier("checkCloudConnection")
        Text(connection.isEnabled
          ? "Checks a tiny temporary record in your private iCloud storage, then removes it. No tasks, messages, or repositories are sent."
          : "iCloud checking is unavailable in this build.")
          .font(.footnote).foregroundStyle(.secondary)
        Text("Pair each Mac separately to allow remote work. A successful connection check does not pair a Mac.")
          .font(.footnote).foregroundStyle(.secondary)
      }
    }
  }

  @ViewBuilder
  private var status: some View {
    switch connection.state {
    case .unchecked:
      Label("Not checked", systemImage: "icloud")
    case .checking:
      Label("Checking connection…", systemImage: "icloud")
    case let .verified(check):
      Label("Connection verified", systemImage: "checkmark.icloud")
        .foregroundStyle(.green)
      Text("Checked \(check.verifiedAt.formatted(date: .abbreviated, time: .shortened))")
        .font(.footnote).foregroundStyle(.secondary)
      Text("The temporary record was read back and removed.")
        .font(.footnote).foregroundStyle(.secondary)
    case let .failed(error):
      Label("Connection not verified", systemImage: "exclamationmark.icloud")
        .foregroundStyle(.orange)
      Text(error.localizedDescription)
        .font(.footnote).foregroundStyle(.secondary)
    }
  }
}
