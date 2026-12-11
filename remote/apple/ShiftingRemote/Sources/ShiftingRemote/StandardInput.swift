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
import Foundation

/// Standard input's bytes as they come, read on a thread of their own, since Linux's Foundation has no async bytes for a file: what
/// a link helper serves its protocol from.
public func standardInputBytes() -> AsyncStream<UInt8> {
  AsyncStream { continuation in
    Thread.detachNewThread {
      while case let data = FileHandle.standardInput.availableData, !data.isEmpty {
        data.forEach { continuation.yield($0) }
      }
      continuation.finish()
    }
  }
}
