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

/// Settings › Usage: one Mac's plan limits as small line charts, and the tokens its tasks used. Usage moves slowly, so the page
/// shows the copy it saved last and asks the Mac again only once that is a quarter of an hour old.
struct UsagePage: View {
  @Environment(AppStore.self) private var store
  @Environment(CompanionSyncService.self) private var sync
  @State private var picked: UUID?
  @State private var allMacs = true
  private let zone = TimeZone.current.identifier

  var body: some View {
    let macs = Feed(store: store, sync: sync).macs
    let mac = macs.first { $0.id == picked } ?? macs.first
    let reads = Dictionary(uniqueKeysWithValues: macs.map { ($0.id, read($0.id)) })
    let shown = mac.flatMap { reads[$0.id]?.data }
    SettingsPage(title: String(localized: "Usage")) {
      if let mac {
        TimelineView(.periodic(from: .now, by: 60)) { context in
          let now = context.date.timeIntervalSince1970 * 1000
          VStack(alignment: .leading, spacing: 24) {
            MacChooser(macs: macs, mac: mac, checked: shown.map { Date(milliseconds: $0.generatedAt) }) { picked = $0 }
            if let shown {
              UsageLimits(usage: shown, now: now)
              UsageTokens(usages: allMacs ? macs.compactMap { reads[$0.id]?.data } : [shown], allMacs: $allMacs, macCount: macs.count)
            } else {
              Text(reads[mac.id]?.message ?? String(localized: "Waiting for \(mac.name)…"))
                .slateText(.muted).foregroundStyle(Slate.mutedForeground)
            }
          }
        }
      } else {
        Text("Pair a Mac to see its usage.").slateText(.muted).foregroundStyle(Slate.mutedForeground)
      }
    }
    .refreshable {
      for address in addresses(macs: macs.map(\.id), shown: mac?.id) {
        await sync.load(address.query, macID: address.macID, store: store)
      }
    }
    .modifier(ReadPolling(addresses: addresses(macs: macs.map(\.id), shown: mac?.id), interval: .seconds(900), background: true, freshFor: .seconds(900)))
  }

  /// The shown Mac, and every Mac while their tokens are added up.
  private func addresses(macs: [UUID], shown: UUID?) -> [ReadAddress] {
    (allMacs ? macs : shown.map { [$0] } ?? []).map { ReadAddress(macID: $0, query: .usage(zone: zone)) }
  }

  private func read(_ macID: UUID) -> (data: ReadUsage?, message: String?) {
    if store.isPreview {
      return macID == Feed(store: store, sync: sync).macs.first?.id ? (SampleData.usage(now: .now), nil) : (nil, nil)
    }
    let state = sync.reads.state(.usage(zone: zone), macID: macID)
    guard case let .usage(value) = state.data else {
      return (nil, state.isUnavailable || state.message != nil ? String(localized: "This Mac didn't answer. If it runs an older Shifting, update it to see its usage.") : nil)
    }
    return (value, nil)
  }
}

/// The Mac whose limits are shown, as a menu when there are several, and when its copy was read.
private struct MacChooser: View {
  let macs: [MacBadge]
  let mac: MacBadge
  let checked: Date?
  let pick: (UUID) -> Void

  var body: some View {
    HStack(spacing: 12) {
      Menu {
        ForEach(macs) { badge in
          Button(badge.name) { pick(badge.id) }
        }
      } label: {
        HStack(spacing: 6) {
          DesignIcon("laptop", size: 16)
          Text(mac.name).slateText(.ui)
          DesignIcon("chevron-down", size: 14).foregroundStyle(Slate.mutedForeground)
        }
        .foregroundStyle(Slate.foreground).padding(.horizontal, 12).frame(minHeight: 44)
        .background(Slate.card, in: RoundedRectangle(cornerRadius: Slate.controlRadius))
        .overlay(RoundedRectangle(cornerRadius: Slate.controlRadius).stroke(Slate.input))
      }
      .disabled(macs.count < 2)
      .accessibilityLabel(String(localized: "Choose a Mac, \(mac.name)"))
      if let checked {
        Text("Checked \(checked.formatted(date: .omitted, time: .shortened))").slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
      }
    }
  }
}

/// Each account's limits, one line chart apiece, and what each API key has left to spend.
private struct UsageLimits: View {
  let usage: ReadUsage
  let now: Double

  var body: some View {
    let plans = usage.accounts.filter { !$0.isKey }
    let keys = usage.accounts.filter(\.isKey)
    VStack(alignment: .leading, spacing: 12) {
      HStack {
        Text("Plan limits").slateText(.caption).foregroundStyle(Slate.mutedForeground).accessibilityAddTraits(.isHeader)
        Spacer()
        Text("Straight line from the rate so far").slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
      }
      ForEach(plans, id: \.id) { account in
        VStack(alignment: .leading, spacing: 14) {
          HStack(alignment: .top, spacing: 8) {
            AgentMark(agent: account.id).padding(.top, 3)
            VStack(alignment: .leading, spacing: 0) {
              Text(account.label).slateText(.ui).foregroundStyle(Slate.foreground)
              if let plan = account.usage.plan {
                Text("\(plan.replacingOccurrences(of: "_", with: " ").capitalized) plan").slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
              }
            }
          }
          if account.usage.windows.isEmpty {
            Text(account.usage.message ?? String(localized: "This account shows no limits.")).slateText(.muted).foregroundStyle(Slate.mutedForeground)
          }
          // Past an hour a copy no longer says where use is heading.
          let stale = now - Double(account.usage.checkedAt) > 3_600_000
          ForEach(account.usage.windows, id: \.id) { limit in
            UsageLimitChart(limit: limit, now: now, stale: stale)
          }
        }
        .padding(.top, 8)
      }
      if plans.contains(where: { !$0.usage.windows.isEmpty }) {
        UsageKey().padding(.top, 4)
      }
      ForEach(keys, id: \.id) { account in
        let parts = account.label.components(separatedBy: " · ")
        HStack(spacing: 8) {
          AgentMark(agent: parts[0])
          (Text(parts[0]).foregroundStyle(Slate.foreground) + Text(parts.count > 1 ? " · \(parts[1])" : "").foregroundStyle(Slate.mutedForeground))
            .slateText(.ui).lineLimit(1)
          Spacer(minLength: 8)
          if account.usage.balances.isEmpty {
            Text(account.usage.message ?? String(localized: "No balance to show")).slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
              .lineLimit(2).multilineTextAlignment(.trailing)
          } else {
            (Text(account.usage.balances.map { $0.amount.formatted(.currency(code: $0.currency)) }.joined(separator: " · ")).foregroundStyle(Slate.foreground)
              + Text(" balance").foregroundStyle(Slate.mutedForeground)).slateText(.ui)
          }
        }
        .padding(.top, 12).overlay(alignment: .top) { Rectangle().fill(Slate.border).frame(height: 1) }
      }
    }
  }
}

/// What the chart's lines mean.
private struct UsageKey: View {
  var body: some View {
    let items: [(String, AnyView)] = [
      (String(localized: "Used so far"), AnyView(Capsule().fill(Slate.foreground).frame(width: 16, height: 2))),
      (String(localized: "At this rate"), AnyView(DashLine(dash: [4, 3], width: 2).foregroundStyle(Slate.mutedForeground))),
      (String(localized: "Even pace"), AnyView(DashLine(dash: [2, 3], width: 1).foregroundStyle(Slate.mutedForeground))),
      (String(localized: "Out until reset"), AnyView(Capsule().fill(Slate.warning).frame(width: 16, height: 4))),
    ]
    let row = { (slice: ArraySlice<(String, AnyView)>) in
      HStack(spacing: 16) {
        ForEach(Array(slice.enumerated()), id: \.offset) { _, item in
          HStack(spacing: 6) {
            item.1
            Text(item.0).slateText(.caption.weight(.regular)).foregroundStyle(Slate.mutedForeground)
          }
        }
      }
    }
    ViewThatFits(in: .horizontal) {
      row(items[...])
      VStack(alignment: .leading, spacing: 6) {
        row(items[0 ..< 2])
        row(items[2 ..< 4])
      }
    }
    .accessibilityHidden(true)
  }
}

private struct DashLine: View {
  let dash: [CGFloat]
  let width: CGFloat

  var body: some View {
    Canvas { context, size in
      var path = Path()
      path.move(to: CGPoint(x: 0, y: size.height / 2))
      path.addLine(to: CGPoint(x: size.width, y: size.height / 2))
      context.stroke(path, with: .foreground, style: StrokeStyle(lineWidth: width, dash: dash))
    }
    .frame(width: 16, height: 4)
  }
}

/// One limit across its span: the use so far, the even pace, and where the rate so far leads by the reset.
struct UsageLimitChart: View {
  let limit: ReadUsageLimit
  let now: Double
  let stale: Bool

  var body: some View {
    let forecast = UsageForecast(limit, now: now, stale: stale)
    let used = Int(forecast.used.rounded())
    let reset = UsageForecast.resetLabel(limit.resetsAt, now: now)
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 8) {
        Text(limit.label).foregroundStyle(Slate.mutedForeground).lineLimit(1)
        Spacer(minLength: 8)
        Text("\(used)% used").foregroundStyle(Slate.foreground).monospacedDigit()
      }
      .slateText(.caption)
      if let span = forecast.span {
        Plot(limit: limit, forecast: forecast, span: span, now: now).frame(height: 56)
      }
      HStack(spacing: 8) {
        HStack(spacing: 4) {
          if forecast.tone != .plain {
            DesignIcon("triangle-alert", size: 13)
          }
          Text(forecast.verdict)
        }
        .foregroundStyle(forecast.tone == .bad ? Slate.destructive : forecast.tone == .warn ? Slate.warningText : Slate.foreground)
        Spacer(minLength: 8)
        if let resetsAt = limit.resetsAt, Double(resetsAt) > now {
          HStack(spacing: 3) {
            DesignIcon("rotate-ccw", size: 11)
            Text(UsageForecast.duration(Double(resetsAt) - now)).monospacedDigit()
          }
          .foregroundStyle(Slate.mutedForeground)
        }
      }
      .slateText(.caption)
    }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(limit.label): \(used)% used. \(forecast.verdict.isEmpty ? "" : "\(forecast.verdict). ")\(reset).")
  }

  private struct Plot: View {
    let limit: ReadUsageLimit
    let forecast: UsageForecast
    let span: (start: Double, reset: Double)
    let now: Double

    var body: some View {
      Canvas { context, size in
        let x = { (time: Double) in (time - span.start) / (span.reset - span.start) * size.width }
        let y = { (percent: Double) in size.height - 2 - min(100, percent) / 100 * (size.height - 4) }
        let nowX = x(now)
        context.fill(Path(CGRect(x: nowX, y: 0, width: size.width - nowX, height: size.height)), with: .color(Slate.muted))
        var ceiling = Path()
        ceiling.move(to: CGPoint(x: 0, y: 2))
        ceiling.addLine(to: CGPoint(x: size.width, y: 2))
        context.stroke(ceiling, with: .color(Slate.border), lineWidth: 1)
        var pace = Path()
        pace.move(to: CGPoint(x: 0, y: size.height - 2))
        pace.addLine(to: CGPoint(x: size.width, y: 2))
        context.stroke(pace, with: .color(Slate.mutedForeground), style: StrokeStyle(lineWidth: 1, dash: [2, 3]))
        var used = Path()
        used.move(to: CGPoint(x: 0, y: y(0)))
        for reading in limit.readings where Double(reading.at) > span.start && Double(reading.at) < now {
          used.addLine(to: CGPoint(x: x(Double(reading.at)), y: y(reading.usedPercent)))
        }
        used.addLine(to: CGPoint(x: nowX, y: y(forecast.used)))
        context.stroke(used, with: .color(Slate.foreground), style: StrokeStyle(lineWidth: 2, lineJoin: .round))
        var lead = Path()
        lead.move(to: CGPoint(x: nowX, y: y(forecast.used)))
        if let out = forecast.outAt {
          lead.addLine(to: CGPoint(x: x(out), y: y(100)))
        } else if let end = forecast.end {
          lead.addLine(to: CGPoint(x: size.width, y: y(end)))
        }
        context.stroke(lead, with: .color(forecast.tone == .warn ? Slate.warningText : Slate.mutedForeground), style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
        let tone = forecast.tone == .bad ? Slate.destructive : Slate.warning
        if let from = forecast.used >= 100 ? now : forecast.outAt {
          var out = Path()
          out.move(to: CGPoint(x: x(from), y: y(100)))
          out.addLine(to: CGPoint(x: size.width, y: y(100)))
          context.stroke(out, with: .color(tone), lineWidth: 4)
          dot(&context, at: CGPoint(x: x(from), y: y(100)), color: tone)
        }
        dot(&context, at: CGPoint(x: nowX, y: y(forecast.used)), color: Slate.foreground)
      }
    }

    private func dot(_ context: inout GraphicsContext, at point: CGPoint, color: Color) {
      context.fill(Path(ellipseIn: CGRect(x: point.x - 6, y: point.y - 6, width: 12, height: 12)), with: .color(Slate.background))
      context.fill(Path(ellipseIn: CGRect(x: point.x - 4, y: point.y - 4, width: 8, height: 8)), with: .color(color))
    }
  }
}
