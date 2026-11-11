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

enum WorkStyle {
  static let attention = Color(uiColor: UIColor { traits in
    traits.userInterfaceStyle == .dark
      ? UIColor(red: 234 / 255, green: 196 / 255, blue: 121 / 255, alpha: 1)
      : UIColor(red: 154 / 255, green: 103 / 255, blue: 0, alpha: 1)
  })
  static let mac = Color(uiColor: UIColor { traits in
    traits.userInterfaceStyle == .dark
      ? UIColor(red: 118 / 255, green: 201 / 255, blue: 194 / 255, alpha: 1)
      : UIColor(red: 27 / 255, green: 124 / 255, blue: 131 / 255, alpha: 1)
  })
}

struct WorkSegmentedControl<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    HStack(spacing: 0) { content }
      .fixedSize(horizontal: false, vertical: true)
      .padding(.horizontal, 2)
      .background {
        RoundedRectangle(cornerRadius: 10).fill(CompanionStyle.field).padding(.vertical, 3)
      }
  }
}

struct WorkSegmentButton: View {
  let title: String
  let selected: Bool
  let action: () -> Void

  init(_ title: String, selected: Bool, action: @escaping () -> Void) {
    self.title = title
    self.selected = selected
    self.action = action
  }

  var body: some View {
    Button(action: action) {
      Text(title).designFont(14, weight: selected ? .semibold : .medium, relativeTo: .subheadline)
        .foregroundStyle(selected ? CompanionStyle.primaryText : CompanionStyle.secondaryText)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, minHeight: 44, maxHeight: .infinity)
        .background {
          if selected {
            RoundedRectangle(cornerRadius: 8).fill(CompanionStyle.surface)
              .shadow(color: .black.opacity(0.16), radius: 1.5, y: 1)
              .padding(.vertical, 5)
          }
        }
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(selected ? [.isSelected] : [])
  }
}

struct WorkSurface<Content: View>: View {
  var spacing: CGFloat = 10
  var radius: CGFloat = 14
  @ViewBuilder var content: Content

  var body: some View {
    VStack(alignment: .leading, spacing: spacing) { content }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(14)
      .background(CompanionStyle.surface, in: RoundedRectangle(cornerRadius: radius))
      .overlay { RoundedRectangle(cornerRadius: radius).strokeBorder(CompanionStyle.border) }
  }
}

struct WorkOriginLabel: View {
  @Environment(AppStore.self) private var store
  let macID: UUID
  var size: CGFloat = 13

  var body: some View {
    HStack(spacing: 5) {
      DesignIcon("monitor", size: size + 1).foregroundStyle(WorkStyle.mac)
      Text(store.macName(macID)).designFont(size, relativeTo: .caption)
    }
    .foregroundStyle(CompanionStyle.secondaryText)
    .frame(minHeight: 18)
  }
}

struct WorkAgeLabel: View {
  let date: Date

  var body: some View {
    TimelineView(.periodic(from: .now, by: 30)) { context in
      Text(age(at: context.date))
        .designFont(13, relativeTo: .caption)
        .foregroundStyle(CompanionStyle.secondaryText)
        .fixedSize().frame(minHeight: 21)
        .accessibilityLabel(date.formatted(date: .abbreviated, time: .shortened))
    }
  }

  private func age(at now: Date) -> String {
    let formatter = DateComponentsFormatter()
    formatter.allowedUnits = [.day, .hour, .minute, .second]
    formatter.maximumUnitCount = 1
    formatter.unitsStyle = .short
    return formatter.string(from: max(0, now.timeIntervalSince(date))) ?? "0 sec"
  }
}

struct WorkItemRow: View {
  let item: WorkItemSummary

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      Image(systemName: item.sourceLabel.localizedCaseInsensitiveContains("local") ? "doc.text" : "ticket")
        .designFont(18).foregroundStyle(CompanionStyle.secondaryText).frame(width: 18).padding(.top, 2)
        .accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 2) {
        Text(item.title).designFont(16, weight: .semibold).lineSpacing(2)
          .foregroundStyle(CompanionStyle.primaryText).fixedSize(horizontal: false, vertical: true)
        Text("\(item.sourceLabel) · \(item.repository)").designFont(13, relativeTo: .caption)
          .foregroundStyle(CompanionStyle.secondaryText).frame(minHeight: 18)
        ViewThatFits(in: .horizontal) {
          HStack(spacing: 8) {
            WorkOriginLabel(macID: item.macID)
            Text("· \(item.statusLabel)").designFont(13, relativeTo: .caption)
          }
          VStack(alignment: .leading, spacing: 3) {
            WorkOriginLabel(macID: item.macID)
            Text(item.statusLabel).designFont(13, relativeTo: .caption)
          }
        }
        .foregroundStyle(CompanionStyle.secondaryText).padding(.top, 5)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      DesignIcon("chevron-right", size: 18).foregroundStyle(CompanionStyle.secondaryText)
        .frame(width: 18).padding(.top, 2).accessibilityHidden(true)
    }
    .padding(.vertical, 12).padding(.leading, 14).padding(.trailing, 12)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
  }
}

struct WorkComposerSurface<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    content
      .padding(.vertical, 8).padding(.leading, 14).padding(.trailing, 8)
      .background(CompanionStyle.surface.opacity(0.96), in: RoundedRectangle(cornerRadius: 26))
      .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26))
      .overlay { RoundedRectangle(cornerRadius: 26).strokeBorder(CompanionStyle.border) }
      .shadow(color: .black.opacity(0.1), radius: 12, y: 6)
  }
}

struct WorkSendButtonStyle: ButtonStyle {
  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .designFont(22, weight: .medium)
      .frame(width: 40, height: 40)
      .foregroundStyle(isEnabled ? Color.white : CompanionStyle.secondaryText)
      .background(isEnabled ? CompanionStyle.accent : CompanionStyle.field, in: Circle())
      .opacity(configuration.isPressed ? 0.7 : 1)
      .frame(minWidth: 44, minHeight: 44)
  }
}

struct WorkStartButtonStyle: ButtonStyle {
  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    configuration.label.designFont(17, weight: .semibold)
      .frame(maxWidth: .infinity, minHeight: 54)
      .foregroundStyle(.white)
      .background(CompanionStyle.success, in: Capsule())
      .opacity(isEnabled ? configuration.isPressed ? 0.7 : 1 : 0.45)
      .shadow(color: .black.opacity(0.12), radius: 10, y: 6)
  }
}

struct WorkStopButtonStyle: ButtonStyle {
  func makeBody(configuration: Configuration) -> some View {
    configuration.label.designFont(13.5, weight: .semibold, relativeTo: .caption)
      .padding(.horizontal, 11).frame(minHeight: 30)
      .foregroundStyle(.red)
      .overlay { Capsule().strokeBorder(.red.opacity(0.24)) }
      .opacity(configuration.isPressed ? 0.7 : 1)
      .frame(minHeight: 44)
  }
}
