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
import ShiftingSync
import SwiftUI
import UIKit
import UserNotifications
import UserNotificationsUI

/// A long-pressed decision: the Mac and kind, the verdict, the command, the facts, then the recommended answer and Open in
/// Shifting as its actions. Only an unlocked phone has the content to show; otherwise the notification's own text stays.
final class NotificationViewController: UIViewController, UNNotificationContentExtension {
  private var host: UIHostingController<AlertCard>?

  func didReceive(_ notification: UNNotification) {
    let request = notification.request.content
    let content = (request.userInfo[AlertContent.userInfoKey] as? String).flatMap { Data(base64Encoded: $0) }
      .flatMap { try? JSONDecoder().decode(AlertContent.self, from: $0) }
    let card = AlertCard(title: request.title.isEmpty ? request.body : request.title, content: content)
    if let host {
      host.rootView = card
    } else {
      let host = UIHostingController(rootView: card)
      host.view.backgroundColor = .clear
      addChild(host)
      view.addSubview(host.view)
      host.view.translatesAutoresizingMaskIntoConstraints = false
      NSLayoutConstraint.activate([host.view.leadingAnchor.constraint(equalTo: view.leadingAnchor), host.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
                                   host.view.topAnchor.constraint(equalTo: view.topAnchor), host.view.bottomAnchor.constraint(equalTo: view.bottomAnchor)])
      host.didMove(toParent: self)
      self.host = host
    }
    preferredContentSize = host?.sizeThatFits(in: CGSize(width: view.bounds.width, height: .greatestFiniteMagnitude)) ?? preferredContentSize
    var actions: [UNNotificationAction] = []
    if let option = content?.option {
      actions.append(UNNotificationAction(identifier: AlertContent.answerAction, title: option.label, options: [.authenticationRequired],
                                          icon: UNNotificationActionIcon(systemImageName: "lock")))
    }
    if let secondary = content?.secondary {
      actions.append(UNNotificationAction(identifier: AlertContent.secondaryAction, title: secondary.label, options: [.authenticationRequired],
                                          icon: UNNotificationActionIcon(systemImageName: "lock")))
    }
    actions.append(UNNotificationAction(identifier: AlertContent.openAction, title: String(localized: "Open in Shifting"), options: [.foreground],
                                        icon: UNNotificationActionIcon(systemImageName: "arrow.up.right")))
    extensionContext?.notificationActions = actions
  }
}

private struct AlertCard: View {
  let title: String
  let content: AlertContent?

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text(title).font(.system(size: 15, weight: .semibold))
      if let content {
        Text(content.verdict).font(.system(size: 17)).lineSpacing(6).fixedSize(horizontal: false, vertical: true)
        if let command = content.command {
          (Text(verbatim: "›_ ").foregroundStyle(Color(white: 0.36)) + Text(command))
            .font(.system(size: 13.5, design: .monospaced)).lineSpacing(5.5)
            .padding(.horizontal, 10).padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(red: 0xEC / 255, green: 0xEE / 255, blue: 0xF1 / 255), in: RoundedRectangle(cornerRadius: 10))
        }
        if !content.facts.isEmpty {
          HStack(spacing: 6) {
            ForEach(content.facts, id: \.text) { fact in
              Label(fact.text, systemImage: fact.icon == "globe" ? "globe" : fact.icon == "timer" ? "timer" : "info.circle")
                .font(.system(size: 13.5)).monospacedDigit()
                .foregroundStyle(fact.tone == .risk ? Color(red: 0xCF / 255, green: 0x22 / 255, blue: 0x2E / 255)
                  : fact.tone == .warn ? Color(red: 0x9A / 255, green: 0x67 / 255, blue: 0) : Color.primary)
                .padding(.horizontal, 10).frame(minHeight: 28)
                .background(fact.tone == .risk ? Color(red: 0xFB / 255, green: 0xE2 / 255, blue: 0xE3 / 255)
                  : fact.tone == .warn ? Color(red: 0xF3 / 255, green: 0xEA / 255, blue: 0xD6 / 255) : Color(white: 0.94), in: Capsule())
            }
          }
        }
      }
    }
    .foregroundStyle(Color(red: 0x1F / 255, green: 0x23 / 255, blue: 0x28 / 255))
    .padding(14)
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}
