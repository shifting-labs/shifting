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

/// Tokens added up over the Macs shown: per day for 30 days, per hour for the last 7, and per model with the three biggest named.
struct TokenSums: Equatable {
  struct Model: Equatable {
    let name: String
    let tokens: Int64
  }

  struct Day: Equatable {
    let date: String
    let tokens: [Int64]
  }

  /// Day totals, oldest first; the last is today.
  let days: [Int64]
  /// The last 7 days, oldest first, a count per hour from midnight.
  let hours: [Day]
  /// The three biggest models, then Other when the rest used any.
  let models: [Model]

  init(_ usages: [ReadUsage]) {
    var byDay: [String: Int64] = [:]
    var byHour: [String: [Int64]] = [:]
    var byModel: [String: Int64] = [:]
    var other: Int64 = 0
    for usage in usages {
      let tokens = usage.tokens
      for row in tokens.days {
        byDay[row.date, default: 0] += row.tokens.reduce(0, +)
        for (index, count) in row.tokens.enumerated() {
          if index < tokens.models.count {
            byModel[Self.name(usage.modelNames.indices.contains(index) ? usage.modelNames[index] : tokens.models[index]), default: 0] += count
          } else {
            other += count
          }
        }
      }
      for row in tokens.hours {
        byHour[row.date] = zip(byHour[row.date] ?? Array(repeating: 0, count: 24), row.tokens).map(+)
      }
    }
    days = byDay.keys.sorted().suffix(30).map { byDay[$0, default: 0] }
    hours = byHour.keys.sorted().suffix(7).map { Day(date: $0, tokens: byHour[$0, default: []]) }
    let ranked = byModel.filter { $0.value > 0 }.sorted { $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value }
    other += ranked.dropFirst(3).reduce(0) { $0 + $1.value }
    models = ranked.prefix(3).map { Model(name: $0.key, tokens: $0.value) } + (other > 0 ? [Model(name: String(localized: "Other"), tokens: other)] : [])
  }

  /// The short name Codex shows for its models, as the Mac does: "GPT-5.6-Codex" reads as "5.6 Codex".
  static func name(_ name: String) -> String {
    name.hasPrefix("GPT-") ? String(name.dropFirst(4)).replacingOccurrences(of: "-", with: " ") : name
  }

  /// Each model's share in whole squares of 100; the largest remainders take what rounding leaves.
  var squares: [Int] {
    let total = models.reduce(0) { $0 + $1.tokens }
    guard total > 0 else { return models.map { _ in 0 } }
    let exact = models.map { Double($0.tokens) / Double(total) * 100 }
    var counts = exact.map { Int($0.rounded(.down)) }
    let left = 100 - counts.reduce(0, +)
    for index in exact.indices.sorted(by: { exact[$0] - exact[$0].rounded(.down) > exact[$1] - exact[$1].rounded(.down) }).prefix(left) {
      counts[index] += 1
    }
    return counts
  }
}

/// The tokens Shifting's tasks used: totals, when agents ran over the last week, and the split by model.
struct UsageTokens: View {
  let usages: [ReadUsage]
  @Binding var allMacs: Bool
  let macCount: Int
  @State private var picked: (day: Int, hour: Int)?

  var body: some View {
    let sums = TokenSums(usages)
    VStack(alignment: .leading, spacing: 16) {
      HStack {
        Text("Tokens").slateText(.caption).foregroundStyle(Slate.mutedForeground).accessibilityAddTraits(.isHeader)
        Spacer()
        if macCount > 1 {
          Menu {
            Button(String(localized: "All Macs")) { allMacs = true }
            Button(String(localized: "This Mac")) { allMacs = false }
          } label: {
            HStack(spacing: 4) {
              Text(allMacs ? String(localized: "All Macs") : String(localized: "This Mac"))
              DesignIcon("chevron-down", size: 14)
            }
            .slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground).frame(minHeight: 44)
          }
        }
      }
      .padding(.bottom, -12)
      if sums.days.allSatisfy({ $0 == 0 }) {
        Text("No agent tasks ran in the last 30 days.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      } else {
        totals(sums)
        VStack(alignment: .leading, spacing: 6) {
          Text(picked.map { said(sums, day: $0.day, hour: $0.hour) } ?? String(localized: "When agents ran, last 7 days"))
            .slateText(.caption.weight(.regular)).foregroundStyle(picked == nil ? Slate.mutedForeground : Slate.foreground)
          punchcard(sums)
        }
        VStack(alignment: .leading, spacing: 10) {
          Text("By model, last 30 days").slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
          squares(sums)
          VStack(spacing: 2) {
            let shares = sums.squares
            ForEach(Array(sums.models.enumerated()), id: \.offset) { index, model in
              HStack(spacing: 8) {
                RoundedRectangle(cornerRadius: 2).fill(color(index, sums)).frame(width: 8, height: 8)
                Text(model.name).slateText(.ui).foregroundStyle(Slate.foreground).lineLimit(1)
                Spacer(minLength: 8)
                Text("\(shares[index])% · \(count(model.tokens))").slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground).monospacedDigit()
              }
              .frame(minHeight: 28)
            }
          }
        }
      }
      Text(allMacs && macCount > 1 ? String(localized: "Counts agent tasks run in Shifting on your Macs.") : String(localized: "Counts agent tasks run in Shifting on this Mac."))
        .slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
    }
    .padding(.top, 20).overlay(alignment: .top) { Rectangle().fill(Slate.border).frame(height: 1) }
  }

  private func totals(_ sums: TokenSums) -> some View {
    let items = [(sums.days.last ?? 0, String(localized: "today")), (sums.days.suffix(7).reduce(0, +), String(localized: "last 7 days")),
                 (sums.days.reduce(0, +), String(localized: "last 30 days"))]
    let item = { (value: Int64, label: String) in
      HStack(alignment: .firstTextBaseline, spacing: 6) {
        Text(count(value)).slateText(.h4).foregroundStyle(Slate.foreground).monospacedDigit()
        Text(label).slateText(.muted).foregroundStyle(Slate.mutedForeground)
      }
    }
    return ViewThatFits(in: .horizontal) {
      HStack(spacing: 24) { ForEach(items, id: \.1) { item($0.0, $0.1) } }
      VStack(alignment: .leading, spacing: 2) { ForEach(items, id: \.1) { item($0.0, $0.1) } }
    }
  }

  /// A dot per hour; its area grows with the tokens. A tap names the hour above it.
  private func punchcard(_ sums: TokenSums) -> some View {
    let label: CGFloat = 36
    let row: CGFloat = 18
    let largest = Double(max(1, sums.hours.flatMap(\.tokens).max() ?? 1))
    return GeometryReader { geometry in
      Canvas { context, size in
        let column = (size.width - label) / 24
        let biggest = min(column - 2, 12)
        for (day, hours) in sums.hours.enumerated() {
          let y = CGFloat(day) * row + row / 2
          context.draw(Text(dayName(hours.date, today: day == sums.hours.count - 1)).font(.system(size: 12)).foregroundStyle(Slate.mutedForeground),
                       at: CGPoint(x: 0, y: y), anchor: .leading)
          for (hour, tokens) in hours.tokens.enumerated() where tokens > 0 {
            let side = max(3, (Double(tokens) / largest).squareRoot() * Double(biggest - 3) + 3)
            let center = CGPoint(x: label + (CGFloat(hour) + 0.5) * column, y: y)
            let on = picked.map { $0.day == day && $0.hour == hour } ?? false
            if on {
              context.fill(Path(ellipseIn: CGRect(x: center.x - side / 2 - 3, y: center.y - side / 2 - 3, width: side + 6, height: side + 6)), with: .color(Slate.foreground))
              context.fill(Path(ellipseIn: CGRect(x: center.x - side / 2 - 1.5, y: center.y - side / 2 - 1.5, width: side + 3, height: side + 3)), with: .color(Slate.background))
            }
            context.fill(Path(ellipseIn: CGRect(x: center.x - side / 2, y: center.y - side / 2, width: side, height: side)), with: .color(Slate.primary))
          }
        }
        for hour in stride(from: 0, to: 24, by: 6) {
          context.draw(Text(hourName(hour)).font(.system(size: 12)).foregroundStyle(Slate.mutedForeground),
                       at: CGPoint(x: label + CGFloat(hour) * column, y: CGFloat(sums.hours.count) * row + 8), anchor: .leading)
        }
      }
      .contentShape(Rectangle())
      .gesture(SpatialTapGesture().onEnded { tap in
        let day = Int(tap.location.y / row)
        guard day >= 0, day < sums.hours.count, tap.location.x >= label else {
          picked = nil
          return
        }
        let hour = min(23, max(0, Int((tap.location.x - label) / ((geometry.size.width - label) / 24))))
        picked = picked.map { $0.day == day && $0.hour == hour } ?? false ? nil : (day, hour)
      })
    }
    .frame(height: CGFloat(sums.hours.count) * row + 18)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(String(localized: "Tokens per hour over the last 7 days"))
  }

  private func squares(_ sums: TokenSums) -> some View {
    let counts = sums.squares
    // Filled model by model, a column at a time, as on the Mac.
    let order = counts.enumerated().flatMap { index, count in Array(repeating: index, count: count) }
    return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 2), count: 20), spacing: 2) {
      ForEach(0 ..< 100, id: \.self) { cell in
        let index = (cell % 20) * 5 + cell / 20
        RoundedRectangle(cornerRadius: 2).fill(index < order.count ? color(order[index], sums) : Slate.muted).aspectRatio(1, contentMode: .fit)
      }
    }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(sums.models.enumerated().map { "\($0.element.name) \(counts[$0.offset])%" }.joined(separator: ", "))
  }

  private func color(_ index: Int, _ sums: TokenSums) -> Color {
    let other = sums.models.last?.name == String(localized: "Other") && index == sums.models.count - 1
    return other ? Slate.chart2 : [Slate.series1, Slate.series2, Slate.series3][min(index, 2)]
  }

  private func said(_ sums: TokenSums, day: Int, hour: Int) -> String {
    let hours = sums.hours[day]
    return "\(dayName(hours.date, today: day == sums.hours.count - 1)), \(hourName(hour)): \(count(hours.tokens[hour])) tokens"
  }

  private func count(_ value: Int64) -> String {
    Double(value).formatted(.number.notation(.compactName).precision(.fractionLength(0 ... 1)))
  }

  private func dayName(_ date: String, today: Bool) -> String {
    if today {
      return String(localized: "Today")
    }
    // The Mac grouped the days by this iPhone's zone, so the date is read in it too.
    return (try? Date(date, strategy: Date.ISO8601FormatStyle(timeZone: .current).year().month().day()))?.formatted(.dateTime.weekday(.abbreviated)) ?? date
  }

  private func hourName(_ hour: Int) -> String {
    (Calendar.current.date(bySettingHour: hour, minute: 0, second: 0, of: .now) ?? .now).formatted(.dateTime.hour())
  }
}
