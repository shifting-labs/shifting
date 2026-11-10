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
import CryptoKit
import Foundation

public struct RequestReceipt: Codable, Equatable, Sendable {
  public enum Status: String, Codable, Sendable {
    case accepted, completed, rejected, uncertain
    public var isTerminal: Bool {
      self == .completed || self == .rejected
    }
  }

  public struct Result: Codable, Equatable, Sendable {
    public enum Kind: String, Codable, Sendable { case assistantMessage, task, review, pullRequest, turn, assistantReply, decision }
    public enum PullRequestOutcome: String, Codable, CaseIterable, Sendable { case merged, mergeQueued, autoMergeEnabled, closed, approved }
    public let kind: Kind
    public let id: String
    public let workspaceID: String?
    public let outcome: PullRequestOutcome?

    public init(kind: Kind, id: String, workspaceID: String? = nil, outcome: PullRequestOutcome? = nil) throws {
      try receiptID(id)
      if let workspaceID {
        try receiptID(workspaceID)
      }
      self.kind = kind
      self.id = id
      self.workspaceID = workspaceID
      guard outcome == nil || kind == .pullRequest && workspaceID != nil else { throw PairingError.invalidData }
      self.outcome = outcome
    }

    private enum CodingKeys: String, CodingKey { case kind, id, workspaceID, outcome }
    public init(from decoder: any Decoder) throws {
      let v = try decoder.container(keyedBy: CodingKeys.self)
      try self.init(kind: v.decode(Kind.self, forKey: .kind), id: v.decode(String.self, forKey: .id), workspaceID: v.decodeIfPresent(String.self, forKey: .workspaceID),
                    outcome: v.decodeIfPresent(PullRequestOutcome.self, forKey: .outcome))
    }
  }

  public let version: Int
  public let requestID: UUID
  public let grantID: UUID
  public let phoneID: UUID
  public let macID: UUID
  public let accountScope: String
  public let wireHash: String
  public let requestExpiresAt: Int64
  public let revision: Int64
  public let status: Status
  public let protectedOutcome: Bool
  public let message: String
  public let acceptedAt: Int64
  public let updatedAt: Int64
  public let expiresAt: Int64
  public let result: Result?

  public init(version: Int = 1, requestID: UUID, grantID: UUID, phoneID: UUID, macID: UUID, accountScope: String,
              wireHash: String, requestExpiresAt: Int64, revision: Int64, status: Status, protectedOutcome: Bool, message: String,
              acceptedAt: Int64, updatedAt: Int64, expiresAt: Int64, result: Result? = nil) throws
  {
    try PairingValidation.version(version)
    try PairingValidation.account(accountScope)
    try PairingValidation.account(wireHash)
    guard requestExpiresAt >= 0, revision > 0, acceptedAt >= 0, updatedAt >= acceptedAt, expiresAt > updatedAt,
          !message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, message.utf8.count <= 2048 else { throw PairingError.invalidData }
    self.version = version
    self.requestID = requestID
    self.grantID = grantID
    self.phoneID = phoneID
    self.macID = macID
    self.accountScope = accountScope
    self.wireHash = wireHash
    self.requestExpiresAt = requestExpiresAt
    self.revision = revision
    guard status.isTerminal || protectedOutcome else { throw PairingError.invalidData }
    self.status = status
    self.protectedOutcome = protectedOutcome
    self.message = message
    self.acceptedAt = acceptedAt
    self.updatedAt = updatedAt
    self.expiresAt = expiresAt
    self.result = result
    guard result?.outcome == nil || status == .completed, try encoded().count <= 10 * 1024 else { throw PairingError.invalidData }
  }

  private enum CodingKeys: String, CodingKey {
    case version, requestID, grantID, phoneID, macID, accountScope, wireHash, requestExpiresAt, revision, status, protectedOutcome, message, acceptedAt, updatedAt, expiresAt, result
  }

  public init(from decoder: any Decoder) throws {
    let v = try decoder.container(keyedBy: CodingKeys.self)
    try self.init(version: v.decode(Int.self, forKey: .version), requestID: v.decode(UUID.self, forKey: .requestID), grantID: v.decode(UUID.self, forKey: .grantID),
                  phoneID: v.decode(UUID.self, forKey: .phoneID), macID: v.decode(UUID.self, forKey: .macID), accountScope: v.decode(String.self, forKey: .accountScope),
                  wireHash: v.decode(String.self, forKey: .wireHash), requestExpiresAt: v.decode(Int64.self, forKey: .requestExpiresAt), revision: v.decode(Int64.self, forKey: .revision),
                  status: v.decode(Status.self, forKey: .status), protectedOutcome: v.decode(Bool.self, forKey: .protectedOutcome), message: v.decode(String.self, forKey: .message), acceptedAt: v.decode(Int64.self, forKey: .acceptedAt),
                  updatedAt: v.decode(Int64.self, forKey: .updatedAt), expiresAt: v.decode(Int64.self, forKey: .expiresAt), result: v.decodeIfPresent(Result.self, forKey: .result))
  }

  public func encoded() throws -> Data {
    try PairingCodec.encode(self)
  }

  public static func decode(_ data: Data) throws -> Self {
    try PairingCodec.decode(Self.self, from: data, maximumBytes: 10 * 1024)
  }

  public static func hash(of request: SignedPayload) -> String {
    SHA256.hash(data: request.payload).map { String(format: "%02x", $0) }.joined()
  }

  /// Receipt leases are independent of command admission expiry; accepted work may finish later.
  public func check(request signed: SignedPayload, mac: DevicePublicIdentity, accountScope: String) throws {
    let authorization = try RemoteRequestAuthorization.decode(signed.payload)
    let request = try RemoteRequest.decode(authorization.request)
    guard self.accountScope == accountScope, request.accountScope == accountScope else { throw PairingError.wrongAccount }
    guard macID == mac.id, macID == request.destinationMacID, phoneID == request.phoneID,
          requestID == request.requestID, grantID == authorization.grantID else { throw PairingError.wrongDevice }
    guard wireHash == Self.hash(of: signed), requestExpiresAt == Int64((request.expiresAt.timeIntervalSince1970 * 1000).rounded()) else { throw PairingError.invalidData }
    if let outcome = result?.outcome {
      guard case let .writePullRequest(action, target) = request.operation, result?.workspaceID == target.workspaceID else { throw PairingError.invalidData }
      switch (action, outcome) {
      case (.merge, .merged), (.merge, .mergeQueued), (.merge, .autoMergeEnabled), (.close, .closed), (.approve, .approved): break
      default: throw PairingError.invalidData
      }
    }
  }

  public func checkCurrent(now: Int64) throws {
    guard now >= 0, updatedAt <= now || updatedAt - now <= PairingValidation.clockSkew else { throw PairingError.notYetValid }
    guard expiresAt > now else { throw PairingError.expired }
    guard expiresAt - now <= PairingValidation.receiptLifetime + PairingValidation.clockSkew else { throw PairingError.invalidData }
  }

  public func checkSupersedes(_ previous: Self) throws {
    guard requestID == previous.requestID, grantID == previous.grantID, phoneID == previous.phoneID, macID == previous.macID,
          accountScope == previous.accountScope, wireHash == previous.wireHash, requestExpiresAt == previous.requestExpiresAt,
          acceptedAt == previous.acceptedAt, revision >= previous.revision, updatedAt >= previous.updatedAt else { throw PairingError.invalidData }
    if previous.status.isTerminal {
      guard status == previous.status, result == previous.result else { throw PairingError.invalidData }
    }
    if previous.status == .uncertain {
      guard status != .accepted else { throw PairingError.invalidData }
    }
    if revision == previous.revision {
      guard status == previous.status, protectedOutcome == previous.protectedOutcome, message == previous.message, result == previous.result, updatedAt == previous.updatedAt,
            expiresAt >= previous.expiresAt, protectedOutcome || expiresAt == previous.expiresAt else { throw PairingError.invalidData }
    }
  }
}

public extension SignedPayload {
  func verifiedReceipt(request: SignedPayload, mac: DevicePublicIdentity, accountScope: String, now: Int64) throws -> RequestReceipt {
    try verify(publicKey: mac.publicKey, purpose: .remoteReceipt)
    let value = try RequestReceipt.decode(payload)
    try value.check(request: request, mac: mac, accountScope: accountScope)
    try value.checkCurrent(now: now)
    return value
  }
}

private func receiptID(_ value: String) throws {
  guard !value.isEmpty, value.utf8.count <= 256,
        !value.unicodeScalars.contains(where: CharacterSet.whitespacesAndNewlines.union(.controlCharacters).contains) else { throw PairingError.invalidData }
}
