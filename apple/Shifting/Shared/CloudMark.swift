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

/// The Cloud host's mark: a cloud on a filled tile, wherever the app names a computer, so a task host never reads as a Mac. A bare cloud
/// glyph stays iCloud's: the way a phone reaches a Mac.
struct CloudMark: View {
  var size: CGFloat = 32

  var body: some View {
    let (glyph, radius): (CGFloat, CGFloat) = switch size {
    case ..<24: (11, 4)
    case ..<36: (16, 8)
    case ..<48: (20, 10)
    case ..<60: (28, 14)
    default: (32, 16)
    }
    DesignIcon("cloud", size: glyph).foregroundStyle(Slate.primaryForeground)
      .frame(width: size, height: size)
      .background(Slate.primary, in: RoundedRectangle(cornerRadius: radius))
      .accessibilityHidden(true)
  }
}

/// A computer as a line names it: the Cloud host after its mark, in the line's own size; a Mac by its name alone.
struct ComputerName: View {
  let mac: MacBadge

  var body: some View {
    if mac.isHost {
      HStack(spacing: 6) {
        CloudMark(size: 16)
        Text(mac.name).fontWeight(.medium).foregroundStyle(Slate.foreground).lineLimit(1)
      }
    } else {
      Text(mac.name).lineLimit(1)
    }
  }
}
