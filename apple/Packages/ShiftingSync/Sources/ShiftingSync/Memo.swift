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
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif
import Foundation

public extension SignaturePurpose {
  /// The memo keys a device knows, given to another device of its person.
  static let memoKeys = SignaturePurpose("memoKeys")
}

/// Sealing what a person keeps in their memo, so their own devices open it and the server that keeps it can't. A device seals with the
/// first of the 32-byte keys it knows, and gives all of them to the others, which open whatever any of them sealed.
///
/// The sealed bytes are a version, the first 8 bytes of the key's SHA-256, a 12-byte nonce, the AES-256-GCM ciphertext and its 16-byte
/// tag, bound to what they are and to their ID, so the server can't pass one off as another.
public enum Memo {
  public enum Part: String, Sendable {
    /// A note's words, and what its files are called.
    case message
    case file
    /// A picture's small version.
    case small
  }

  /// How many bytes sealing adds.
  public static let sealBytes = 37
  private static let version: UInt8 = 1

  public static func newKey() -> Data {
    SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) }
  }

  public static func seal(_ plain: Data, as part: Part, id: UUID, with key: Data) throws -> Data {
    guard let sealed = try AES.GCM.seal(plain, using: SymmetricKey(data: key), authenticating: binding(part, id)).combined else { throw PairingError.invalidData }
    return Data([version]) + keyID(key) + sealed
  }

  /// Nil when none of these keys sealed it, as with one that a new device still waits for, or when it isn't what was sealed.
  public static func open(_ sealed: Data, as part: Part, id: UUID, with keys: [Data]) -> Data? {
    guard sealed.count >= sealBytes, sealed.first == version, let key = keys.first(where: { sealed.dropFirst().starts(with: keyID($0)) }),
          let box = try? AES.GCM.SealedBox(combined: Data(sealed.dropFirst(9))) else { return nil }
    return try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: binding(part, id))
  }

  private static func keyID(_ key: Data) -> Data {
    Data(SHA256.hash(data: key).prefix(8))
  }

  private static func binding(_ part: Part, _ id: UUID) -> Data {
    Data("Shifting.memo.\(part.rawValue)\n\(id.uuidString.lowercased())".utf8)
  }
}

/// What a device knows of its person's account and memo itself, whatever the server says: who's in the account, by its book, the memo's keys, and
/// how far each of the other devices knows the book.
///
/// A key belongs to a round, which begins once a device is out. What's sealed takes a key of the newest, which that device never gets, and the
/// older ones still open what they sealed. So a device gets keys only once it said that it knows who's out: one that hasn't heard yet would pass
/// them on.
public struct MemoRing: Codable, Equatable, Sendable {
  public struct Key: Codable, Equatable, Sendable {
    public let key: Data
    public let round: Int

    public init(key: Data, round: Int) {
      (self.key, self.round) = (key, round)
    }
  }

  /// Keys in the order in which others should have them, as they may have no room for all.
  struct Keys: Codable, Equatable, Sendable {
    /// Those that came as their round was the newest one, the last first; and those from before that, what mattered most to whoever told them first.
    var rounds: [Key]
    var before: [Key] = []

    var all: [Key] {
      rounds + before
    }

    var count: Int {
      rounds.count + before.count
    }

    /// Those from before this round. Of the ones that came by the round the newest and the oldest come first: a device that isn't its person's any more
    /// can have made the others make any number, and what was there before that, or came after, is at the ends.
    func order(before round: Int) -> [Key] {
      let past = rounds.filter { $0.round < round }
      return MemoRing.inTurn([past.indices.map { past[Self.end($0, of: past.count)] }, before])
    }

    /// The one that comes last there.
    func last(before round: Int) -> Key? {
      let past = rounds.filter { $0.round < round }
      return past.count > before.count ? past[Self.end(past.count - 1, of: past.count)] : before.last
    }

    private static func end(_ turn: Int, of count: Int) -> Int {
      turn.isMultiple(of: 2) ? turn / 2 : count - 1 - turn / 2
    }

    mutating func drop(_ key: Key) {
      rounds.removeAll { $0 == key }
      before.removeAll { $0 == key }
    }

    func map(_ change: (Key) -> Key) -> Keys {
      Keys(rounds: rounds.map(change), before: before.map(change))
    }
  }

  /// How far another device knows the book, and how many keys it has.
  struct Standing: Codable, Equatable, Sendable {
    var number: Int
    var head: Data
    var keys: Int
  }

  /// Another device that this one is paired with: by its key, and by which pairings, each of which their person made.
  public struct Pairing: Codable, Equatable, Sendable {
    let key: Data
    let ids: Set<UUID>

    public init(key: Data, ids: Set<UUID>) {
      (self.key, self.ids) = (key, ids)
    }
  }

  /// The account that a phone goes by: its server, with the key that this phone saw there, and the ID which that one gives it.
  public struct Home: Codable, Equatable, Sendable {
    public let host: String
    public let pin: String?
    public let account: UUID

    public init(host: String, pin: String?, account: UUID) {
      (self.host, self.pin, self.account) = (host, pin, account)
    }
  }

  /// This device's own ID.
  public var own: UUID?
  /// The keys that this device made, and those that each other one told.
  private(set) var made: Keys
  private(set) var told: [UUID: Keys] = [:]
  /// The account's first device, and the book that this device goes on with, which may be of an account it was in before: see `book`.
  public private(set) var account: UUID?
  public private(set) var known: AccountBook?
  /// On a phone: the account in which it took that book.
  public var home: Home?
  /// Its server no longer keeps what came after the book that this device has, so it can't hear who was taken off since.
  public var isCutOff = false
  /// It asks to join, or was let in and nobody told it who else is: then these are the devices whose digits its person said to match. What it knew
  /// from before counts for nothing until then, as whoever was taken off meanwhile would still be in it; or until one of these lets it in again by
  /// that very book, after all that it knows of.
  private var asks: Set<UUID>?
  /// What this device's person did that the book hasn't yet. Whom they took off is out here from then on.
  public private(set) var steps: [AccountChange.Step] = []
  private var standings: [UUID: Standing] = [:]
  /// Whom this device let in, by the comparison that each takes its word on the account by, as what it was told then may be lost.
  public private(set) var answered: [UUID: Data] = [:]
  /// The phones paired with this computer, or this phone's Macs; nil until it's told once. And which pairings each of those had that was taken off by
  /// then: they're over, whatever any clock says, and only one that its person makes after that counts.
  private var paired: [UUID: Pairing]?
  private var over: [UUID: Set<UUID>] = [:]
  /// This phone's Macs that its person paired it with just now, and until when each may bring it into its account.
  private var bringing: [UUID: Int64] = [:]
  /// Those it's paired with that are or were in the account which it has.
  private var here: Set<UUID> = []
  /// The other account that a device of this one speaks of, as one of this phone's Macs does once it's in another one itself; and those of this phone's
  /// Macs that name another server than its account's.
  private var elsewhere: [UUID: UUID] = [:]
  public var away: Set<UUID> = []

  /// As many of its own as this device keeps, and as many as others told it, of which one of them each from earlier rounds: more than a person's
  /// devices ever make, and few enough to be saved.
  static let mostOwn = 256
  static let mostTold = 768
  static let mostOfOne = 256
  /// Older than any round: it opens what it sealed, here and on each device that this one tells.
  private static let past = -1
  /// The same, for this device alone: whoever is in the account it was let in to may be out where the key is from.
  private static let held = -2
  /// Newer than any, while the book doesn't have a step yet that takes someone off: no other device gets it before.
  private static let ahead = Int.max
  /// How long after its person paired it with a Mac that one may bring a phone into its account.
  private static let toBring: Int64 = 86_400_000
  /// Whom one change takes off, at the most: they fit in it, with room.
  private static let mostTaken = 64

  public init(key: Data = Memo.newKey()) {
    made = Keys(rounds: [Key(key: key, round: 0)])
  }

  /// Where one from before there were books has all of its keys.
  private enum FormerKeys: CodingKey {
    case keys
  }

  private enum CodingKeys: CodingKey {
    case own, made, told, account, known, home, isCutOff, asks, steps, standings, answered, paired, over, here, bringing, elsewhere, away
  }

  public init(from decoder: any Decoder) throws {
    let values = try decoder.container(keyedBy: CodingKeys.self)
    own = try values.decodeIfPresent(UUID.self, forKey: .own)
    made = try values.decodeIfPresent(Keys.self, forKey: .made) ?? Keys(rounds: decoder.container(keyedBy: FormerKeys.self).decode([Key].self, forKey: .keys))
    told = try values.decodeIfPresent([UUID: Keys].self, forKey: .told) ?? [:]
    account = try values.decodeIfPresent(UUID.self, forKey: .account)
    known = try values.decodeIfPresent(AccountBook.self, forKey: .known)
    home = try values.decodeIfPresent(Home.self, forKey: .home)
    isCutOff = try values.decodeIfPresent(Bool.self, forKey: .isCutOff) ?? false
    asks = try values.decodeIfPresent(Set<UUID>.self, forKey: .asks)
    steps = try values.decodeIfPresent([AccountChange.Step].self, forKey: .steps) ?? []
    standings = try values.decodeIfPresent([UUID: Standing].self, forKey: .standings) ?? [:]
    answered = try values.decodeIfPresent([UUID: Data].self, forKey: .answered) ?? [:]
    paired = try values.decodeIfPresent([UUID: Pairing].self, forKey: .paired)
    over = try values.decodeIfPresent([UUID: Set<UUID>].self, forKey: .over) ?? [:]
    here = try values.decodeIfPresent(Set<UUID>.self, forKey: .here) ?? []
    bringing = try values.decodeIfPresent([UUID: Int64].self, forKey: .bringing) ?? [:]
    elsewhere = try values.decodeIfPresent([UUID: UUID].self, forKey: .elsewhere) ?? [:]
    away = try values.decodeIfPresent(Set<UUID>.self, forKey: .away) ?? []
  }

  /// Who's in the account, once this device knows; nil again while it asks to join.
  public var book: AccountBook? {
    asks == nil ? known : nil
  }

  /// The newest round's first, the same one on each device that has them all. The first one seals.
  public var keys: [Key] {
    let all = made.all + told.values.flatMap(\.all), newest = all.map(\.round).max()
    return all.sorted { $0.round == $1.round ? $0.round == newest && $0.key.lexicographicallyPrecedes($1.key) : $0.round > $1.round }
  }

  /// The key that seals now; nil while the one for this round couldn't be saved, as the ones before may be known to whoever is out, and while this
  /// device doesn't know who's in its account now, whose others may never open what it seals.
  public var seals: Data? {
    guard asks == nil, !isCutOff, !isLeftBehind, let newest = keys.first else { return nil }
    return newest.round >= (isTakingOff ? Self.ahead : known?.round ?? newest.round) ? newest.key : nil
  }

  /// A device of the account, which this device's person didn't take off.
  public func counts(_ id: UUID) -> Bool {
    book?.member(id) != nil && !out.contains(id)
  }

  /// One that may have the memo's keys once it knows who's out: no task host, as others may run it.
  public func lets(_ id: UUID) -> Bool {
    counts(id) && known?.member(id)?.device.kind != .host
  }

  /// The pairings that are over: another device was taken off since.
  public func pairingsOver(with id: UUID) -> Set<UUID> {
    paired?[id]?.ids.intersection(over[id] ?? []) ?? []
  }

  /// Those that this device is paired with by nothing else. A computer that's in again counts by the pairing it had, as its person compared digits
  /// with it. A phone needs a new one, whoever let it in: otherwise each Mac that slept through its removal would bring it back. A task host has
  /// no pairings of its own, so on it a phone counts while it's in.
  public var ended: Set<UUID> {
    let isHost = own.flatMap { known?.member($0)?.device.kind } == .host
    return Set((paired ?? [:]).filter { id, one in
      let isIn = book?.member(id).map { ($0.device.kind != .phone || isHost) && $0.device.publicKey == one.key } ?? false
      return !isIn && over[id].map(one.ids.isSubset(of:)) ?? false
    }.keys)
  }

  /// This device is paired with it, by a pairing that isn't over.
  public func isPaired(with id: UUID) -> Bool {
    paired?[id] != nil && !ended.contains(id)
  }

  /// Whom it knows as taken off, for the book of an account that begins anew: a phone may still be paired with a Mac that slept through that.
  public var knownGone: [UUID] {
    ((known?.gone ?? []).filter { known?.member($0) == nil } + steps.flatMap(\.taken)).reduce(into: []) { ids, id in
      if id != own, !ids.contains(id) {
        ids.append(id)
      }
    }
  }

  /// One of this phone's Macs is in another account by now, or none is in this one, and it can't go along yet: it wouldn't hear who's taken off there.
  private var isLeftBehind: Bool {
    (home != nil || own.flatMap { book?.member($0)?.device.kind } == .phone) && (isAlone || away.union(elsewhere.keys).contains(where: lets))
  }

  /// As far as this phone knows it's in no account that one of its Macs is in.
  private var isAlone: Bool {
    own.flatMap { book?.member($0) } == nil || !(paired ?? [:]).keys.contains(where: lets)
  }

  /// Those that the book still has, though not for long: whom this device's person took off, with the phones that no other computer has.
  private var out: Set<UUID> {
    let off = Set(steps.flatMap(\.taken))
    let phones = (known?.members ?? []).filter { one in
      one.device.kind == .phone && one.by.allSatisfy { off.contains($0) || $0 == own && steps.contains(.unpair(one.id)) }
    }
    return off.union(phones.map(\.id))
  }

  /// It knows the account as this device does, and has as many keys as this one tells.
  public func hasAll(_ id: UUID) -> Bool {
    mayHaveKeys(id) && standings[id]?.keys ?? 0 >= share.count
  }

  /// What it said of the book isn't what this device knows, so one of them was told something else, or it's in another account.
  public func disagrees(_ id: UUID) -> Bool {
    guard elsewhere[id] == nil else { return true }
    guard let book, let standing = standings[id], let head = book.head(at: standing.number) else { return false }
    return head != standing.head
  }

  /// What it last said is from before someone was taken off, so it may still let that one in: it's away, or the server doesn't pass on the change.
  public func missesRemoval(_ id: UUID) -> Bool {
    guard counts(id), id != own, let book, let standing = standings[id] else { return false }
    return standing.number < book.round
  }

  private func mayHaveKeys(_ id: UUID) -> Bool {
    guard lets(id), !isTakingOff, let book, let standing = standings[id], standing.number >= book.round else { return false }
    return book.head(at: standing.number) == standing.head
  }

  private var isTakingOff: Bool {
    !out.isEmpty
  }

  /// This device's person begins the book of an account, with it as the first one.
  public mutating func begin(_ first: AccountBook) {
    begin(first, by: nil, in: first.members[0].id)
  }

  /// The book of the account with this first device, as the device that let this one in told it, or a Mac that this phone is paired with. What
  /// this device knew before still counts for something: unless it's told a book that goes on from its own, whoever was taken off there is taken off
  /// here too, and whoever they let in; and its keys from before go to nobody, but for an account that the other device itself began.
  public mutating func begin(_ told: AccountBook, by teller: UUID?, in root: UUID) {
    if let book, book.goesOn(from: told) {
      // The word was on its way for a while, and this device has all of that and more by now.
      account = root
      return
    }
    let isSame = told.id == known?.id, goesOn = known.map { told.goesOn(from: $0) } ?? true
    let wasOut = Set(goesOn ? steps.flatMap(\.taken) : knownGone)
    // In another account its person let each computer in by its digits, whatever was before. A phone comes in by any that it's still paired with.
    var off = Set(told.members.filter { wasOut.contains($0.id) && (isSame || $0.device.kind == .phone) }.map(\.id))
    off.subtract([teller, own].compactMap(\.self))
    for one in told.members where one.device.kind != .phone && ![teller, own].contains(one.id) && known?.member(one.id) == nil && one.by.contains(where: off.contains) {
      off.insert(one.id)
    }
    let isTold = goesOn || told.members[0].by.isEmpty && told.members[0].id == teller ?? own
    func past(_ one: Key) -> Key {
      Key(key: one.key, round: isTold && one.round != Self.held ? Self.past : Self.held)
    }
    (made, self.told) = (made.map(past), self.told.mapValues { $0.map(past) })
    (account, known, home, isCutOff, asks) = (root, told, isSame ? home : nil, false, nil)
    (standings, answered, elsewhere, away, here) = ([:], [:], [:], [], isSame ? here : [])
    steps = off.isEmpty ? [] : [.takeOff(off.sorted { $0.uuidString < $1.uuidString })]
    end(told.gone + off)
    settle()
  }

  /// This device asks to join an account.
  public mutating func ask() {
    asks = known.map { _ in [] }
  }

  /// Its person said that the digits match that one's.
  public mutating func confirm(_ other: UUID) {
    asks?.insert(other)
  }

  /// What the server says comes in the book after that many changes, of which this device may have some. A phone that one takes off stays paired
  /// until this computer's app ends that.
  public mutating func follow(_ changes: [SignedChange], after number: Int) {
    guard var next = known, (0 ... next.number).contains(number) else { return }
    for change in changes.dropFirst(next.number - number) {
      let before = next
      let made = next.follow(change)
      known = next
      guard let made, let step = made.step else { continue }
      if made.madeBy == own {
        // However the connection broke since it was said, it's done.
        steps = steps.compactMap { one in
          let left = one.taken.filter { !step.taken.contains($0) }
          return one == step || !one.taken.isEmpty && left.isEmpty ? nil : one.taken.isEmpty ? one : .takeOff(left)
        }
      } else {
        // A Mac that its person signed out wasn't taken off: its phone just isn't in this account by it any more.
        end(step.taken.filter { $0 != made.madeBy || before.member($0)?.device.kind == .phone })
      }
      if case let .letIn(device) = step, device.id == own, next.has(device), asks?.contains(made.madeBy) == true {
        asks = nil
      }
      // Whom a device lets in once its person took it off here goes along, in one change with it: whoever runs the server could hold back a second.
      if let new = next.members.last, before.member(new.id) == nil, new.device.kind != .phone, new.by.contains(where: out.contains) {
        takeAlong(new.id)
      }
    }
    let ended = ended
    steps.removeAll { step in
      if case let .letIn(device) = step {
        ended.contains(device.id)
      } else {
        false
      }
    }
    settle()
  }

  /// They were taken off, so the pairings that there are with them are over. While this device doesn't know any yet, see `pair`.
  private mutating func end(_ ids: [UUID]) {
    guard let paired else { return }
    for id in ids {
      over[id, default: []].formUnion(paired[id]?.ids ?? [])
    }
  }

  /// Those that came and went again meanwhile needn't be named, so however many there were, the change stays short.
  private mutating func takeAlong(_ id: UUID) {
    guard let index = steps.firstIndex(where: { !$0.taken.isEmpty }) else { return }
    let ids = steps[index].taken
    steps[index] = .takeOff((ids.count < Self.mostTaken ? ids : ids.filter { known?.member($0) != nil }) + [id])
  }

  /// This device's person lets one in; the book has it once the server took it.
  public mutating func letIn(_ device: AccountChange.Device) {
    steps.append(.letIn(device))
    settle()
  }

  /// This device tells that one, which its person let in, who's in the account.
  public mutating func answer(_ id: UUID, comparison: Data) {
    if answered.count >= AccountBook.mostMembers, let other = answered.keys.randomElement() {
      answered[other] = nil
    }
    answered[id] = comparison
  }

  /// This device's person takes these off, which are out here from then on. A phone among them is no longer this computer's.
  public mutating func takeOff(_ ids: [UUID]) {
    end(ids)
    steps.removeAll { step in
      if case let .letIn(device) = step {
        ids.contains(device.id)
      } else {
        false
      }
    }
    steps.append(.takeOff(ids))
    settle()
  }

  /// This device's person doesn't want this any more, as one that waits to be let in compares anew.
  public mutating func finish(_ step: AccountChange.Step) {
    steps.removeAll { $0 == step }
    settle()
  }

  /// The Macs that this phone is paired with now. One that its person paired it with just now may bring it into its account, and those of before no
  /// more: whichever of them comes back later, the last one is where its person wants this phone.
  public mutating func pair(withMacs macs: [UUID: Pairing], now: Int64) {
    let new = paired.map { paired in macs.filter { !$0.value.ids.subtracting(paired[$0.key]?.ids ?? []).isEmpty } } ?? [:]
    if !new.isEmpty {
      bringing = new.mapValues { _ in now + Self.toBring }
    }
    learn(macs)
    bringing = bringing.filter { macs[$0.key] != nil && $0.value > now }
  }

  /// This phone's person paired it with that Mac just now, and it hasn't heard from it about their account yet.
  public func waits(for mac: UUID) -> Bool {
    bringing[mac] != nil
  }

  /// This phone's Macs that are in another account by now: it goes along with one only when its person pairs the two again. Those that tell it so are
  /// where its server has it too. One that only names another place is where it belongs if it never was in the account that this phone has, unless this
  /// phone has none there.
  public var moved: Set<UUID> {
    Set((paired ?? [:]).keys).subtracting(ended).filter { !waits(for: $0) && (elsewhere[$0] != nil || (isAlone || here.contains($0)) && away.contains($0)) }
  }

  /// This phone has to be paired again, with any Mac of its account, and its person hasn't just done that.
  public var needsPairing: Bool {
    isCutOff && bringing.isEmpty
  }

  /// This phone goes by the book of that one, which it has to ask for: it has none yet, or its person paired the two just now.
  public func wouldGoAlong(with mac: UUID) -> Bool {
    known == nil || waits(for: mac)
  }

  /// The phones paired with this computer now, each by its pairings. The book has them as such, and no others, once these steps are in it.
  public mutating func pair(with phones: [(device: AccountChange.Device, ids: Set<UUID>)]) {
    learn(Dictionary(phones.map { ($0.device.id, Pairing(key: $0.device.publicKey, ids: $0.ids)) }, uniquingKeysWith: { $1 }))
    let ended = ended
    steps.removeAll { step in
      if case let .letIn(device) = step {
        device.kind == .phone
      } else {
        false
      }
    }
    steps += (known?.members ?? []).filter { paired?[$0.id] == nil }.map { .unpair($0.id) } + phones.filter { !ended.contains($0.device.id) }.map { .letIn($0.device) }
    settle()
  }

  /// The pairings there are now. The first ones that this device hears of were there before, so whoever is out by then is out by them.
  private mutating func learn(_ new: [UUID: Pairing]) {
    let off = out.union(known?.gone ?? [])
    if paired == nil {
      for id in off where over[id] == nil {
        over[id] = new[id]?.ids ?? []
      }
    }
    // Whoever was paired anew may have been in another account since this one was told of it.
    for (id, pairing) in new where paired.map({ $0[id] != pairing }) ?? false {
      standings[id] = nil
    }
    paired = new
    over = over.filter { new[$0.key] != nil || off.contains($0.key) }
    noteHere()
  }

  private mutating func noteHere() {
    here = here.union((paired ?? [:]).keys.filter(lets)).filter { paired?[$0] != nil }
  }

  /// Another device doesn't know any more what this one told it.
  public mutating func forget(_ id: UUID) {
    standings[id] = nil
  }

  /// What to tell another device of the account: how far this one knows the book, and the keys once the other said that it knows who's out, if
  /// this one has them to give. A phone that asked for the book, with this question, gets it whole from the computer it's paired with.
  public func word(for id: UUID, from own: UUID, withKeys: Bool = true, question: UUID? = nil) -> MemoKeys? {
    guard let book, book.member(id) != nil else { return nil }
    return MemoKeys(from: own, to: id, book: book.id, number: book.number, head: book.head, keys: withKeys && mayHaveKeys(id) ? share : nil,
                    whole: question != nil && standings[id] == nil && paired?[id] != nil ? book.forAnother : nil, question: question)
  }

  /// The keys that this device tells: those of this round, and of the ones from before as many as another device takes from one. Every other one is its
  /// own, as nobody else may have those, and in between, in turn, what each other device told.
  private var share: [Key] {
    let round = known?.round ?? 0
    func order(_ keys: Keys) -> [Key] {
      keys.order(before: round).filter { $0.round != Self.held }
    }
    let others = told.sorted { $0.key.uuidString < $1.key.uuidString }.map { order($0.value) }
    return keys.filter { $0.round >= round } + Self.inTurn([order(made), Self.inTurn(others)]).prefix(Self.mostOfOne)
  }

  /// The first of each, then the second.
  private static func inTurn(_ lists: [[Key]]) -> [Key] {
    (0 ..< (lists.map(\.count).max() ?? 0)).flatMap { turn in lists.compactMap { turn < $0.count ? $0[turn] : nil } }
  }

  /// Another device of the account says how far it knows the book, and its keys count here too, if this one keeps any. A change of the book comes from
  /// the server alone, which hands the same to each: one that a device told only some would leave them apart. `own` is this device: once it's out
  /// itself, no key counts here. On a phone, `root` is the first device of the account that a Mac it's paired with is in, for a word from that one.
  public mutating func take(_ word: MemoKeys, from other: DevicePublicIdentity, own: DevicePublicIdentity, root: UUID? = nil, withKeys: Bool = true, now: Int64) {
    if let root, let told = word.whole, told.isFor(own, from: other) {
      if mayBring(told, by: other.id, now: now) {
        begin(told, by: other.id, in: root)
      }
      bringing[other.id] = nil
    }
    if let known, paired?[other.id] != nil || counts(other.id) {
      elsewhere[other.id] = word.book == known.id ? nil : word.book
    }
    guard let book, book.member(own.id) != nil, counts(other.id), word.book == book.id else { return }
    (elsewhere[other.id], standings[other.id]) = (nil, Standing(number: word.number, head: word.head, keys: word.keys?.count ?? 0))
    if !disagrees(other.id) {
      // A Mac that goes by the very book this phone has brings it nowhere else; one that's further on may have to, if this phone is cut off.
      if book.head(at: word.number) == word.head {
        bringing[other.id] = nil
      }
      if withKeys, lets(other.id) {
        take(word.keys ?? [], from: other.id)
      }
    }
  }

  /// Whether this phone goes by the book that one of its Macs tells: by any while it has none, and by that of one its person just paired it with. It
  /// never goes along by itself, not even when its account begins anew: whoever has the only Mac that it's paired with could lead it away then, and
  /// it wouldn't hear in its own account that this Mac was taken off.
  private func mayBring(_ told: AccountBook, by mac: UUID, now: Int64) -> Bool {
    guard let known else { return true }
    // The one it has, the server keeps up to date, unless this phone is cut off.
    return bringing[mac] ?? 0 > now && !ended.contains(mac) && (isAlone || isCutOff || !told.goesOn(from: known) && !known.goesOn(from: told))
  }

  private mutating func take(_ given: [Key], from other: UUID) {
    let round = known?.round ?? 0
    // One that this device had from before, for itself alone, the others may have after all.
    var have = Set(keys.filter { $0.round != Self.held }.map(\.key)), room = Self.mostTold - told.values.reduce(0) { $0 + $1.count }
    for one in given where have.insert(one.key).inserted {
      // No round is ahead of the one that this device knows, or it would outlast the device that told it.
      let key = Key(key: one.key, round: min(max(one.round, Self.past), round)), isNew = key.round == round, theirs = told[other] ?? Keys(rounds: [])
      // Each device makes one a round, so there are no more than devices.
      guard isNew ? theirs.rounds.count(where: { $0.round == round }) < AccountBook.mostMembers : theirs.before.count < Self.mostOfOne else { continue }
      if room <= 0 {
        // Whoever told the most makes room, with what comes last, but not with a key of this round. For one from before only while that leaves the
        // two more even: so devices that have no room for all of each other's come to an end with it.
        let rest = told.sorted { $0.value.count > $1.value.count }.lazy.compactMap { teller, keys in keys.last(before: round).map { (teller, $0, keys.count) } }
        guard let (most, last, count) = rest.first, isNew || count > theirs.count + 1 else { continue }
        told[most]?.drop(last)
        room += 1
      }
      if isNew {
        told[other, default: Keys(rounds: [])].rounds.insert(key, at: 0)
      } else {
        told[other, default: Keys(rounds: [])].before.append(key)
      }
      room -= 1
    }
  }

  /// Only its keys are saved, so no other seals.
  fileprivate mutating func keep(_ saved: MemoRing) {
    (made, told) = (saved.made, saved.told)
  }

  private mutating func settle() {
    let (book, own) = (known, own)
    steps = steps.reduce(into: []) { steps, step in
      guard let book, let own else { return }
      let isWanted = switch step {
      case let .letIn(device): book.takes(device, by: own)
      // That someone was taken off is said even when they aren't in: one of the others may just be letting them in. A task host would say it
      // without end, as nobody takes it from one.
      case .takeOff: book.member(own)?.device.kind != .host
      case let .unpair(phone): book.member(phone)?.device.kind == .phone && book.member(phone)?.by.contains(own) == true
      }
      if isWanted, !steps.contains(step) {
        steps.append(step)
      }
    }
    noteHere()
    standings = standings.filter { book?.member($0.key) != nil }
    elsewhere = elsewhere.filter { book?.member($0.key) != nil || paired?[$0.key] != nil }
    answered = answered.filter { book == nil || book?.member($0.key) != nil }
    let round = isTakingOff ? Self.ahead : book?.round ?? 0
    if !isTakingOff {
      made = made.map { $0.round == Self.ahead ? Key(key: $0.key, round: round) : $0 }
    }
    if keys.first?.round ?? Self.held < round {
      // Of too many of its own the oldest and the last ones stay: so many rounds only come from someone who wants those gone.
      if made.rounds.count >= Self.mostOwn {
        made.rounds.remove(at: Self.mostOwn / 4)
      }
      made.rounds.insert(Key(key: Memo.newKey(), round: round), at: 0)
    }
  }
}

private extension AccountChange.Step {
  /// Whom it takes off.
  var taken: [UUID] {
    if case let .takeOff(ids) = self {
      ids
    } else {
      []
    }
  }
}

/// What a device tells another of its person's about their account and memo: how far it knows the account's book, and the memo's keys.
public struct MemoKeys: Codable, Equatable, Sendable {
  public let version: Int
  public let from: UUID
  public let to: UUID
  public let book: UUID
  public let number: Int
  public let head: Data
  public let keys: [MemoRing.Key]?
  /// The whole book, for a phone from a computer it's paired with.
  public let whole: AccountBook?
  /// Made up by a phone that asks for the book, and said again with it. So one from an earlier time, which whoever runs the server may hand out
  /// again, is no answer.
  public let question: UUID?

  public init(from: UUID, to: UUID, book: UUID, number: Int, head: Data, keys: [MemoRing.Key]? = nil, whole: AccountBook? = nil, question: UUID? = nil) {
    version = 1
    self.from = from
    self.to = to
    self.book = book
    self.number = number
    self.head = head
    self.keys = keys
    self.whole = whole
    self.question = question
  }

  public func signed(by device: DeviceIdentity) throws -> SignedPayload {
    try device.sign(payload: PairingCodec.encode(self), purpose: .memoKeys)
  }

  /// A phone's word that it knows no account that it's in: it asks one of its Macs for the book of theirs.
  public static func asking(from: UUID, to: UUID, question: UUID) -> MemoKeys {
    MemoKeys(from: from, to: to, book: to, number: 0, head: Data(count: 32), question: question)
  }

  public var asks: Bool {
    head == Data(count: 32)
  }

  /// Whoever has this one learns nothing from the other.
  public func says(_ other: MemoKeys) -> Bool {
    book == other.book && number == other.number && keys == other.keys && (whole != nil || other.whole == nil) && question == other.question
  }

  public static func open(_ signed: SignedPayload, from: UUID, to: UUID, publicKey: Data) throws -> MemoKeys {
    let word = try PairingCodec.decode(MemoKeys.self, from: signed.verify(publicKey: publicKey, purpose: .memoKeys), maximumBytes: SignedPayload.maximumPayloadBytes)
    guard word.version == 1 else { throw PairingError.unsupportedVersion }
    guard word.from == from, word.to == to, word.number >= 0, word.head.count == 32, word.keys?.count ?? 0 <= MemoRing.mostOwn + MemoRing.mostTold,
          word.keys?.allSatisfy({ $0.key.count == 32 }) ?? true else { throw PairingError.invalidData }
    return word
  }
}

/// A device's ring, kept where its identity is. A key counts once it's saved, as one that's lost loses every note it sealed.
public final class MemoKeeper: @unchecked Sendable {
  private let lock = NSLock()
  private var kept: MemoRing
  /// It couldn't be saved as it is, so the next change tries again, whether it changes something or not.
  private var isUnsaved = false
  private let save: @Sendable (MemoRing) throws -> Void

  public init(_ ring: MemoRing = MemoRing(), save: @escaping @Sendable (MemoRing) throws -> Void = { _ in }) {
    kept = ring
    self.save = save
  }

  public var ring: MemoRing {
    lock.withLock { kept }
  }

  public func change(_ edit: (inout MemoRing) -> Void) {
    lock.withLock {
      var next = kept
      edit(&next)
      guard next != kept || isUnsaved else { return }
      isUnsaved = (try? save(next)) == nil
      if isUnsaved {
        next.keep(kept)
      }
      kept = next
    }
  }

  /// The ring in `stored`, or a new one, saved before anything is sealed with it. What doesn't read is an error, never a reason for a new one.
  static func load(_ stored: Data?, save: @escaping @Sendable (Data) throws -> Void) throws -> MemoKeeper {
    let keep: @Sendable (MemoRing) throws -> Void = { ring in
      let data = try PairingCodec.encode(ring)
      // Nothing that couldn't be read back.
      guard data.count <= SignedPayload.maximumPayloadBytes else { throw PairingError.invalidData }
      try save(data)
    }
    if let stored {
      let ring = try JSONDecoder().decode(MemoRing.self, from: stored)
      guard !ring.keys.isEmpty, ring.keys.allSatisfy({ $0.key.count == 32 }) else { throw PairingError.keychainUnavailable }
      return MemoKeeper(ring, save: keep)
    }
    let ring = MemoRing()
    try keep(ring)
    return MemoKeeper(ring, save: keep)
  }
}
