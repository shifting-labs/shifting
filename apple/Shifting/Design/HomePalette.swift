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

/// The Assistant Home design's state colours, each with its tints: a share of the colour over the card (white, or #292D35 dark).
enum Hue: CaseIterable {
  case green, red, amber, blue, purple, grey, accent, ink

  private var hex: (light: UInt32, dark: UInt32) {
    switch self {
    case .green: (0x1A7F37, 0x3FB950)
    case .red: (0xCF222E, 0xFF8589)
    case .amber: (0x9A6700, 0xEAC479)
    case .blue: (0x0969DA, 0x58A6FF)
    case .purple: (0x8250DF, 0xA371F7)
    case .grey: (0x59636E, 0x9198A1)
    case .accent: (0x6D28D9, 0xC4B5FD)
    case .ink: (0x1F2328, 0xE2E5E9)
    }
  }

  var color: Color {
    SH.color(hex.light, hex.dark)
  }

  /// The design's tints are 16 % (tiles), 17 % (badges, chips) or 24 % (a stuck row's tile).
  func tint(_ share: Double = 0.16) -> Color {
    SH.color(Self.mix(hex.light, 0xFFFFFF, share), Self.mix(hex.dark, 0x292D35, share))
  }

  static func mix(_ color: UInt32, _ base: UInt32, _ share: Double) -> UInt32 {
    [16, 8, 0].reduce(UInt32(0)) { result, shift in
      let a = Double((color >> UInt32(shift)) & 255), b = Double((base >> UInt32(shift)) & 255)
      return result | (UInt32((a * share + b * (1 - share)).rounded()) << UInt32(shift))
    }
  }
}

/// Assistant Home colours beyond the v3 tokens.
enum HomeInk {
  /// A progress segment not yet done.
  static let segmentOff = SH.color(0xDDE1E6, 0x3A4049)
  /// A card's verdict under its subject's title, a step back from the title's ink.
  static let verdictUnderTitle = SH.color(0x424A53, 0xC5CCD5)
  /// The inline confirm's tinted box and its red button.
  static let confirmBox = SH.color(0xF9E5E6, 0x4D3C43)
  /// The Going on block: a warm "working" tint, its border, a stuck row and its action button's border.
  static let working = SH.color(0xFBF6EA, 0x3E3C34)
  static let workingLine = SH.color(0xE9E1C8, 0x4A4637)
  static let stuckRow = SH.color(0xFDECB4, 0x4D4429)
  static let stuckButtonLine = SH.color(0xD8CFAE, 0x5B5540)
  /// A looks-stuck card's background.
  static let stuckCard = SH.color(0xFFFAEB, 0x353127)
  /// A card a notification just opened.
  static let highlight = SH.color(0xF7F3FF, 0x2F2A40)
  static let highlightLine = SH.color(0xC4B5FD, 0x6D28D9)
  /// All caught up's check tile.
  static let caughtTile = SH.color(0xDCEFE0, 0x2C4434)
  /// The selected tab's pill.
  static let selectedTab = SH.color(0xFFFFFF, 0x4A505B)
}
