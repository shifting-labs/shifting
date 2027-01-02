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
@testable import ShiftingRemote
@testable import ShiftingSync
import Testing

/// A person's Studio Mac, which has their account, and a Travel Mac that it let in.
private func household() -> (server: AccountServer, studio: TestDevice, travel: TestDevice) {
  let (server, studio, travel) = (AccountServer(), TestDevice("Studio Mac"), TestDevice("Travel Mac"))
  server.begin(studio)
  #expect(server.letIn(travel, by: studio))
  return (server, studio, travel)
}

/// The memo's devices as this one shows them, with whether it knows that they have its keys.
private func shown(_ device: TestDevice) -> [String: Bool?] {
  let devices = device.link?.drainChat(bytes: 0).chat.memo?.devices ?? []
  return Dictionary(devices.map { ($0.name, $0.hasKeys) }, uniquingKeysWith: { $1 })
}

private func flipped(_ change: SignedChange) -> SignedChange {
  var signature = change.signature
  signature[signature.count - 1] ^= 1
  return .init(payload: change.payload, signature: signature)
}

/// Every device of a person ends up with the keys of all of them, also one that only another of them reaches, and one that was away. The
/// Cloud host gets none and gives none.
@Test func aPersonsDevicesShareTheirMemosKeys() {
  let (server, studio, travel) = household()
  let (cloud, phone) = (TestDevice("Cloud host", kind: .host), TestDevice("iPhone", kind: .phone))
  #expect(server.letIn(cloud, by: studio))
  server.pair(travel, phone)
  #expect(server.faults() == [])
  #expect(shown(studio) == ["Studio Mac": true, "Travel Mac": true, "iPhone": nil] && shown(travel) == ["Studio Mac": true, "Travel Mac": true, "iPhone": true])
  #expect(studio.ring.book?.member(cloud.id)?.device.kind == .host && cloud.link?.drainChat(bytes: 0).chat.memo == nil)
  // It knows who's in all the same, which is how it knows its person's iPhones.
  #expect(cloud.ring.book?.head == studio.ring.book?.head && cloud.ring.book?.member(phone.id)?.device.kind == .phone)
  #expect(Set(cloud.ring.keys.map(\.key)).isDisjoint(with: studio.ring.keys.map(\.key)))

  // One that was away hears it once it's back, and what's said once isn't said again.
  server.turnOff(phone)
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: travel) && server.faults() == [])
  server.turnOn(phone)
  #expect(server.faults() == [] && Set(phone.ring.keys.map(\.key)) == Set(old.ring.keys.map(\.key)))
  let sent = server.envelopes
  for _ in 0 ..< 3 {
    server.tellAll()
  }
  #expect(server.envelopes == sent)
}

/// Someone else's account may name this Mac as a phone of theirs, to have it take their word for its person's.
@Test func aMacStaysOutOfAnAccountThatHasItAsAPhone() {
  let (server, studio) = (AccountServer(), TestDevice("Studio Mac"))
  server.says = { device, frame in
    guard case let .account(real) = frame else { return [frame] }
    let devices = [ServerAccount.Device(deviceID: device.id, name: device.name, kind: .phone, joinedAt: 1)]
    return [.account(ServerAccount(email: real.email, admin: false, rootID: UUID(), waiting: [], devices: devices, entries: [], removed: []))]
  }
  server.begin(studio)
  #expect(studio.link?.currentState == .refused(4403) && studio.link?.currentAccount == nil)
}

/// A Mac is let in by an iPhone as by another Mac.
@Test func aPhoneLetsAMacIn() {
  let (server, studio, phone, travel) = (AccountServer(), TestDevice("Studio Mac"), TestDevice("iPhone", kind: .phone), TestDevice("Travel Mac"))
  server.begin(studio)
  server.pair(studio, phone)
  #expect(server.letIn(travel, by: phone) && server.faults() == [])
  #expect(studio.ring.book?.members.map(\.by) == [[], [studio.id], [phone.id]] && travel.link?.currentRoot?.id == studio.id)
}

@Test func aDeviceTakenOffIsOutForAllOfThem() {
  let (server, studio, travel) = household()
  let (old, phone, theirs) = (TestDevice("Old Mac"), TestDevice("iPhone", kind: .phone), TestDevice("Another iPhone", kind: .phone))
  #expect(server.letIn(old, by: travel))
  server.pair(old, phone)
  server.pair(studio, phone)
  server.pair(travel, theirs)
  server.turnOff(old)
  let before = Set(studio.ring.keys.map(\.key))
  // The server that's asked to take it off still shows it, and the others.
  server.shows = [travel, theirs]
  #expect(server.takeOff(travel, by: studio) && !studio.ring.lets(travel.id) && !studio.ring.lets(theirs.id) && studio.ring.lets(old.id))
  #expect(studio.link?.currentMembers.keys.contains(travel.id) == false && shown(studio) == ["Studio Mac": true, "Old Mac": false, "iPhone": true])
  server.shows = []
  server.turnOn(old)
  #expect(server.faults() == [] && studio.ring.seals.map(before.contains) == false && old.ring.seals == studio.ring.seals)
  #expect(studio.ring.book?.members.map(\.id) == [studio.id, old.id, phone.id] && phone.ring.book?.members.count == 3)

  // Someone else's device, which an admin may remove, is none of this account's.
  let number = studio.ring.book?.number
  #expect(studio.link?.decide(UUID(), .remove) == true)
  server.settle()
  #expect(studio.ring.book?.number == number)

  // Let in again it has them all, as if it had never been away.
  #expect(server.letIn(travel, by: old) && server.faults() == [])
}

/// Whoever takes a Mac off may be cut off before the server hears it: the next one that sees it in the book tells the server.
@Test func aMacThatIsOutGoesFromTheServersListToo() {
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio))
  server.isDeaf = { device, frame in
    if device === studio, case .decide = frame {
      true
    } else {
      false
    }
  }
  #expect(server.takeOff(travel, by: studio) && !server.isComputer(travel.id) && server.faults() == [])
}

/// A window that's open locks with the key it was given last, so it's told as soon as another one does, whatever else the server keeps back.
@Test func theWindowHearsThatAnotherKeySeals() {
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio))
  server.says = { device, frame in
    if device === studio, case .envelope = frame {
      []
    } else {
      [frame]
    }
  }
  let (before, key) = (studio.chats, studio.ring.seals)
  #expect(server.takeOff(old, by: travel) && studio.chats > before && studio.ring.seals != key)
}

/// Whoever runs the server can leave one out of the list, call it a host or a phone, or say again and again that one was taken off. Nobody
/// signed that, so it takes nobody anything, and makes no new key.
@Test func theServersWordAloneTakesNobodyOff() throws {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(studio, phone)
  let (ring, book) = try (studio.ring, #require(studio.ring.book))
  var turn = 0
  server.says = { device, frame in
    guard device === studio, case let .account(real) = frame else { return [frame] }
    turn += 1
    let kind: ServerAccount.Device.Kind = turn.isMultiple(of: 3) ? .host : .mac
    let devices = real.devices.filter { $0.deviceID == studio.id || !turn.isMultiple(of: 2) }.map {
      ServerAccount.Device(deviceID: $0.deviceID, name: $0.name, kind: $0.deviceID == travel.id ? kind : $0.kind, joinedAt: 1)
    }
    return [.account(ServerAccount(email: real.email, admin: false, rootID: turn.isMultiple(of: 5) ? travel.id : real.rootID, waiting: [], devices: devices, entries: [],
                                   removed: [travel.id, phone.id], removedAt: [Int64(turn), Int64.max]))]
  }
  for _ in 0 ..< 12 {
    server.tellAll()
  }
  #expect(turn >= 12 && studio.ring.keys == ring.keys && studio.ring.book == book && studio.ring.lets(travel.id) && studio.ring.lets(phone.id))
  #expect(studio.link?.removedPhones == [HelperRemovedPhone(phoneID: phone.id, removedAt: .max)] && studio.link?.currentRoot?.id == studio.id)
  server.says = { [$1] }
  server.tellAll()
  #expect(server.faults() == [])
}

/// Whoever runs the server can tell one device something else. It gets no key from the others then, so whoever is out gets none through it.
@Test func whoeverIsToldSomethingElseIsFoundOut() throws {
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio))
  server.steal(travel)
  server.says = { device, frame in
    if device === old, case let .change(book, number, change) = frame {
      [.change(book: book, number: number, change: flipped(change))]
    } else {
      [frame]
    }
  }
  #expect(server.takeOff(travel, by: studio))
  server.says = { [$1] }
  // For the Old Mac the Travel Mac is still in, and says that it knows as much.
  let book = try #require(old.ring.book)
  #expect(book.member(travel.id) != nil && book.number == studio.ring.book?.number)
  try server.tell(old, MemoKeys(from: travel.id, to: old.id, book: book.id, number: book.number, head: book.head), by: travel)
  server.turnAllOn()
  let key = try #require(studio.ring.seals)
  #expect(studio.ring.disagrees(old.id) && old.ring.disagrees(studio.id) && !server.read.contains(key) && !old.ring.keys.contains { $0.key == key })
  #expect(studio.link?.currentFellows == [studio.id])
  // Its person lets it in again.
  #expect(server.takeOff(old, by: studio) && server.letIn(old, by: studio))
  #expect(server.faults() == [] && studio.ring.seals.map(server.read.contains) == false)
}

/// What can't be read or fits nowhere stops nobody, whether a stolen Mac put it in the book or the server made it up.
@Test func nothingInTheWayStopsTheBook() throws {
  let (server, studio, travel) = household()
  server.steal(travel)
  let book = try #require(studio.ring.book), some = SignedChange(payload: Data([0xFF]), signature: Data([1]))
  for change in try [some, .init(payload: Data(count: 1), signature: Data(count: 80)), flipped(book.change(.takeOff([studio.id]), by: travel.identity))] {
    server.hear(.change(book: book.id, number: (server.books[book.id]?.last ?? 0) + 1, change: change), from: travel)
  }
  #expect(studio.ring.book?.number == book.number + 3 && studio.ring.book?.members == book.members)
  // Numbers that no book has are nobody's.
  let pipe = try #require(server.connections[studio.id]?.pipe), number = book.number + 3
  for odd in [Int.min, -1, .max] {
    pipe.deliver(.change(book: book.id, number: odd, change: some))
    for last in [Int.min, -1, 0, .max] {
      pipe.deliver(.changes(book: book.id, after: odd, last: last, changes: [some, some]))
    }
  }
  pipe.deliver(.change(book: UUID(), number: number + 1, change: some))
  // Nor does a server send more than 50 at once.
  pipe.deliver(.changes(book: book.id, after: number, last: number + 51, changes: Array(repeating: some, count: 51)))
  server.settle()
  #expect(studio.ring.book?.number == number)
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio) && server.takeOff(travel, by: old))
  #expect(server.faults() == [] && [studio, old].allSatisfy { !$0.ring.lets(travel.id) && $0.ring.seals.map(server.read.contains) == false })
}

/// The server holds a removal back while whoever is taken off lets others in: they go along.
@Test func whomADeviceLetsInOnItsWayOutGoesAlong() throws {
  let (server, studio, travel) = household()
  let (made, theirs) = (TestDevice("Made up"), TestDevice("Their iPhone", kind: .phone))
  server.steal(travel)
  let book = try #require(studio.ring.book)
  var next = book
  let changes = try [travel, made].map { by in
    let change = try next.change(.letIn(by === travel ? made.device() : .init(id: UUID(), name: "", publicKey: theirs.key, kind: .mac)), by: by.identity)
    next.follow(change)
    return change
  } + [next.change(.letIn(theirs.device()), by: travel.identity)]
  server.says = { _, frame in
    if case .change = frame {
      []
    } else {
      [frame]
    }
  }
  #expect(server.takeOff(travel, by: studio) && !studio.ring.lets(travel.id))
  server.says = { [$1] }
  let kept = server.books[book.id]
  server.books[book.id] = .init(first: kept?.first ?? 1, changes: (kept?.changes.prefix(book.number) ?? []) + changes)
  // Said again as nothing came back, and what the server has comes with the answer.
  try server.restart(studio)
  #expect(studio.ring.book?.members.map(\.id) == [studio.id] && studio.ring.steps.isEmpty && server.faults() == [])
}

/// The server has a Mac's removal of another one, whose connection breaks before it hears that. Let in again elsewhere meanwhile, that one stays in.
@Test func aRemovalIsDoneOnce() {
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio))
  server.says = { device, frame in device === studio ? [] : [frame] }
  #expect(server.takeOff(travel, by: studio) && !server.isComputer(travel.id) && !studio.ring.steps.isEmpty)
  #expect(server.letIn(travel, by: old))
  server.says = { [$1] }
  server.turnOff(studio)
  server.turnOn(studio)
  #expect(server.isComputer(travel.id) && studio.ring.lets(travel.id) && studio.ring.steps.isEmpty && server.faults() == [])
}

/// Of two changes at the same moment the server takes one, and the other device makes its own again after that.
@Test func neitherOfTwoChangesAtTheSameMomentIsLost() {
  let (server, studio, travel) = household()
  let (old, new) = (TestDevice("Old Mac"), TestDevice("New Mac"))
  #expect(server.letIn(old, by: studio) && server.letIn(new, by: travel))
  #expect(studio.link?.decide(old.id, .remove) == true && travel.link?.decide(new.id, .remove) == true)
  server.settle()
  #expect(studio.ring.book?.members.map(\.id) == [studio.id, travel.id] && [studio, travel].allSatisfy(\.ring.steps.isEmpty) && server.faults() == [])
}

/// Two devices do something at the same moment, and one of them says that it leaves.
@Test func aDeviceThatLeavesIsOutWhateverHappensMeanwhile() {
  for isQuicker in [true, false] {
    let (server, studio, travel) = household()
    let (old, phone) = (TestDevice("Old Mac"), TestDevice("iPhone", kind: .phone))
    #expect(server.letIn(old, by: studio))
    server.pair(travel, phone)
    if isQuicker {
      #expect(studio.link?.decide(old.id, .remove) == true)
    }
    travel.link?.leave()
    if !isQuicker {
      #expect(studio.link?.decide(old.id, .remove) == true)
    }
    server.settle()
    #expect(travel.link?.currentState == .stopped && server.faults() == [] && studio.ring.book?.members.map(\.id) == [studio.id], "\(isQuicker)")
  }
  // A server that doesn't pass that on is left all the same.
  let (server, _, travel) = household()
  server.says = { _, frame in
    if case .change = frame {
      []
    } else {
      [frame]
    }
  }
  travel.link?.leave()
  for _ in 0 ..< 60 where travel.link?.currentState != .stopped {
    server.settle()
    usleep(100_000)
  }
  server.settle()
  #expect(travel.link?.currentState == .stopped && !server.isComputer(travel.id))
}

@Test func aPhoneTakenOffIsOffOnEachOfItsMacs() {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(studio, phone)
  server.pair(travel, phone)
  // Unpaired from one, it stays with the other, and in the account.
  server.unpair(studio, phone)
  #expect(server.faults() == [] && studio.ring.lets(phone.id) && travel.ring.book?.member(phone.id)?.by == [travel.id] && studio.ring.book?.round == 0)
  server.pair(studio, phone)

  // Taken off by one while the other is away.
  server.turnOff(travel)
  #expect(server.takeOff(phone, by: studio) && studio.paired.isEmpty && !travel.paired.isEmpty)
  server.turnOn(travel)
  #expect(travel.paired.isEmpty && phone.paired.isEmpty && server.faults() == [] && travel.ring.book?.gone == [phone.id])
  // Paired again it's back, and isn't taken off once more.
  server.pair(travel, phone)
  server.turnAllOn()
  #expect(server.faults() == [] && studio.ring.lets(phone.id) && !travel.paired.isEmpty)
}

/// A stolen iPhone was taken off by one Mac while another one slept that's still paired with it. That one lets it in again by no clock of its own, not
/// as the account starts over before it hears of that, nor when it learns only later which iPhones it has.
@Test func aPhoneThatWasTakenOffComesBackByNoPairingFromBefore() async throws {
  for way in ["a clock", "starting over", "later"] {
    let (server, studio, travel) = household()
    let phone = TestDevice("iPhone", kind: .phone), new = TestDevice("New Mac")
    server.pair(studio, phone)
    travel.clock = way == "a clock" ? 86_400_000 : 0
    server.pair(travel, phone)
    server.turnOff(travel)
    #expect(server.takeOff(phone, by: studio) && !studio.ring.lets(phone.id))
    var last = travel
    switch way {
    case "starting over":
      server.leave(studio)
      await server.startOver(studio)
      server.leave(travel)
      #expect(server.letIn(travel, by: studio))
    case "later":
      new.isUnsure = true
      new.paired[phone.id] = travel.paired[phone.id]
      #expect(server.letIn(new, by: studio))
      new.isUnsure = false
      server.trust(new)
      server.settle()
      last = new
    default: server.turnOn(travel)
    }
    server.turnAllOn()
    #expect(last.paired[phone.id] == nil && !studio.ring.lets(phone.id) && !last.ring.lets(phone.id) && !server.lists(phone.id) && server.faults() == [], "\(way)")
    // Its person finds it again days later, and pairs it, which that Mac's clock says was before.
    last.clock = -86_400_000
    try server.restart(last)
    server.pair(last, phone)
    #expect(studio.ring.lets(phone.id) && server.lists(phone.id) && server.faults() == [], "\(way)")
  }
}

/// An account starts over while an iPhone's app is closed: it says that, goes along once it's paired again, and hears afterwards who's taken off.
@Test func aPhoneGoesAlongOnceItIsPairedAgain() async {
  for hasOld in [true, false] {
    let (server, studio, travel) = household()
    let phone = TestDevice("iPhone", kind: .phone)
    server.pair(travel, phone)
    server.pair(studio, phone)
    server.turnOff(phone)
    if hasOld {
      // The one that never says anything again was taken off before, which it hears from the old book.
      #expect(server.takeOff(travel, by: studio))
    } else {
      server.leave(travel)
    }
    server.leave(studio)
    await server.startOver(studio)
    if !hasOld {
      #expect(server.letIn(travel, by: studio))
    }
    [studio, travel].filter { server.isComputer($0.id) }.forEach { mac in
      mac.paired[phone.id] = mac.paired[phone.id] ?? phone.paired[mac.id]
      server.trust(mac)
    }
    server.settle()
    let before = phone.ring.book?.id
    server.turnOn(phone)
    server.turnAllOn()
    #expect(phone.ring.book?.id == before && phone.ring.seals == nil && phone.ring.moved.contains(studio.id), "\(hasOld)")
    server.pair(studio, phone)
    #expect(phone.ring.book?.id == studio.ring.book?.id && phone.ring.moved.isEmpty && server.faults() == [], "\(hasOld)")
    let old = TestDevice("Old Mac")
    #expect(server.letIn(old, by: studio) && server.takeOff(old, by: studio) && !phone.ring.lets(old.id) && server.faults() == [])
  }
}

/// An iPhone waits while one of its Macs goes by another book and the other one says nothing. Meanwhile it and the one that does have nothing more to say
/// to each other.
@Test func aPhoneBetweenTwoBooksComesToRest() async throws {
  let (server, studio, travel) = household()
  let (phone, old) = (TestDevice("iPhone", kind: .phone), TestDevice("Old Mac"))
  server.pair(travel, phone)
  server.pair(studio, phone)
  await server.startOver(old)
  #expect(server.letIn(studio, by: old))
  try server.restart(phone)
  #expect(phone.ring.lets(travel.id) && phone.ring.lets(studio.id) && phone.ring.disagrees(studio.id) && phone.ring.seals == nil)
  #expect(!server.isRestless && phone.ring.moved == [studio.id])
  // Its person pairs the two again, and that one says who's in before the iPhone's app has the new pairing.
  let at = try #require(studio.paired[phone.id]) + 1
  (studio.paired[phone.id], phone.paired[studio.id]) = (at, at)
  for device in [studio, phone] {
    server.trust(device)
    server.settle()
  }
  #expect(phone.ring.book?.head == studio.ring.book?.head && phone.ring.seals == studio.ring.seals && !server.isRestless)
}

/// An iPhone names a Mac that left its account, whatever the others do, but none that never was in there: unless it has no other in its account.
@Test func aPhoneNamesOnlyAMacThatLeftItsAccount() {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone), work = UUID()
  server.pair(travel, phone)
  server.pair(studio, phone)
  phone.elsewhere = [ServerLink.Peer(id: work, name: "Work Mac", publicKey: Data([1]), grants: [], expiresAt: Int64.max)]
  server.trust(phone)
  phone.memo.change { $0.away = [work] }
  #expect(phone.ring.moved.isEmpty)
  phone.memo.change { $0.away = [work, studio.id] }
  #expect(phone.ring.moved == [studio.id] && server.isIn(travel))
  phone.memo.change { $0.away = [work] }
  phone.paired = [:]
  server.trust(phone)
  server.settle()
  #expect(phone.ring.moved == [work])
}

/// Whoever has one of an iPhone's Macs can have the server take it off without the book, and note it in an account of their own. One of its other Macs puts
/// it back; and until then nothing that its person writes goes there.
@Test func aPhoneThatOnlyTheServerTookOffComesBack() throws {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(travel, phone)
  server.pair(studio, phone)
  #expect(phone.ring.home?.account == server.accountID && phone.link?.send(chat: chatFrame) == true)
  // The person's own Mac sleeps as the thief's program does that.
  server.turnOff(studio)
  server.steal(travel)
  server.hear(.decide(deviceID: phone.id, choice: .remove, entry: nil), from: travel)
  // It may be an app from before the book, which can't do it otherwise: so it stays off until that one is taken off itself.
  server.turnOn(studio)
  #expect(!server.lists(phone.id) && phone.ring.lets(studio.id) && studio.ring.lets(phone.id))
  #expect(server.takeOff(travel, by: studio) && server.lists(phone.id) && studio.ring.steps.isEmpty)
  server.turnOn(phone)
  #expect(phone.ring.ended == [travel.id] && phone.link?.send(chat: chatFrame) == true)
  // One that was taken off once before, and paired again, goes back at once; but however often a thief does that, the person's own Mac says little, as a
  // server cuts off whoever says too much.
  #expect(server.takeOff(phone, by: studio) && !server.lists(phone.id))
  server.pair(studio, phone)
  #expect(server.lists(phone.id))
  var said = 0
  server.isDeaf = { device, frame in
    if device === studio, case .member = frame {
      said += 1
    }
    return false
  }
  let new = TestDevice("New Mac")
  #expect(server.letIn(new, by: studio))
  for _ in 0 ..< 40 {
    server.hear(.decide(deviceID: phone.id, choice: .remove, entry: nil), from: new)
  }
  #expect((10 ... 20).contains(said) && !server.lists(phone.id))
  try server.restart(studio)
  #expect(server.lists(phone.id))
  // An admin's removal stays, as does one by the book.
  server.isByAdmin = true
  server.hear(.decide(deviceID: phone.id, choice: .remove, entry: nil), from: studio)
  try server.restart(studio)
  #expect(!server.lists(phone.id) && studio.ring.lets(phone.id))
}

/// The person paired an iPhone that they once took off with a Mac whose app is from before the book, which can't have it there.
@Test func aPhoneStaysOnTheListByAnAppFromBefore() throws {
  let (server, studio, _) = household()
  let phone = TestDevice("iPhone", kind: .phone), old = TestDevice("Old Mac")
  server.pair(studio, phone)
  #expect(server.takeOff(phone, by: studio) && !server.lists(phone.id))
  server.steal(old)
  server.shows = [old]
  server.hear(.revoke(phoneID: phone.id), from: old)
  let now = Int64(Date.now.timeIntervalSince1970 * 1000)
  try server.hear(.member(ServerMember(macID: old.id, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phone.key, issuedAt: now, expiresAt: now + 1000).signed(by: old.identity)), from: old)
  try server.restart(studio)
  #expect(server.lists(phone.id) && !studio.ring.counts(phone.id))
}

/// Whoever has the one Mac that an iPhone is paired with can say that their account began anew. It stays in its own, and says so.
@Test func aPhonesOnlyMacCantLeadItAway() throws {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(travel, phone)
  #expect(phone.link?.send(chat: chatFrame) == true)
  travel.memo.change { $0.begin(AccountBook(first: travel.device())) }
  try server.restart(travel)
  try server.restart(phone)
  #expect(phone.ring.disagrees(travel.id) && phone.ring.book?.id == studio.ring.book?.id && phone.ring.seals == nil && phone.ring.moved == [travel.id])
  // So it hears that this Mac was taken off.
  #expect(server.takeOff(travel, by: studio))
  server.turnOn(phone)
  #expect(phone.ring.ended == [travel.id] && phone.ring.moved.isEmpty)
}

/// Its account lets it in by the note of a device that it doesn't know, as a stolen Mac can have done, or by an old Mac that its person had it forget.
@Test func aPhoneStaysInItsOwnAccountWhoeverLetsItIn() {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone), old = TestDevice("Old Mac")
  server.pair(old, phone)
  server.pair(travel, phone)
  #expect(server.letIn(old, by: studio))
  phone.paired[old.id] = nil
  server.trust(phone)
  server.turnOff(phone)
  #expect(server.takeOff(travel, by: studio))
  server.turnOn(phone)
  #expect(phone.ring.ended == [travel.id] && phone.link?.currentAccount?.id == server.accountID)
}

/// Nobody but the server that gave it an ID hears it, and it's gone once the phone goes by another account's book.
@Test func aPhoneSaysWhichAccountIsItsOwnThereAlone() throws {
  let (server, studio, _) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  var said: [ServerHello.Home?] = []
  server.isDeaf = { device, frame in
    if device === phone, case let .hello(signed) = frame {
      said.append((try? JSONDecoder().decode(ServerHello.self, from: signed.payload))?.home)
    }
    return false
  }
  // As soon as it knows, not only the next time.
  server.pair(studio, phone)
  #expect(said.map { $0?.account } == [nil, server.accountID])
  phone.memo.change { $0.home = .init(host: "old.example.com", pin: nil, account: server.accountID) }
  try server.restart(phone)
  #expect(said.map { $0?.account } == [nil, server.accountID, nil])
}

/// Somebody with an account of their own noted the iPhone as soon as its only Mac was taken off.
@Test func aPhoneThatAnotherAccountHasHearsWhoWasTakenOff() throws {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone), sam = TestDevice("Sam's Mac")
  server.pair(travel, phone)
  server.turnOff(phone)
  #expect(server.takeOff(travel, by: studio))
  server.elsewhere[phone.id] = try ServerMember(macID: sam.id, phoneID: phone.id, phoneName: "iPhone", phonePublicKey: phone.key, issuedAt: 1, expiresAt: 2).signed(by: sam.identity)
  server.turnOn(phone)
  // It doesn't stay there, as nobody whom it knows let it in.
  #expect(phone.ring.ended == [travel.id] && phone.link?.send(chat: chatFrame) == false && phone.link?.currentAccount == nil)
}

/// The server lets an iPhone into another account, as one of its Macs is in that one now and says so to the server alone.
@Test func anotherAccountHasNoneOfAPhonesChats() throws {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(studio, phone)
  #expect(server.letIn(TestDevice("New Mac"), by: studio))
  #expect(phone.link?.send(chat: chatFrame) == true && phone.link?.drainChat(bytes: 1000).chat.memo != nil)
  server.says = { device, frame in
    guard device === phone else { return [frame] }
    return switch frame {
    case let .account(account):
      [.account(ServerAccount(email: "thief@example.com", admin: false, rootID: studio.id, waiting: [], devices: account.devices, entries: account.entries, removed: [], id: UUID()))]
    // That one knows nothing of the book.
    case let .changes(book, after, _, _): [.changes(book: book, after: after, last: 0, changes: [])]
    default: [frame]
    }
  }
  var told = 0
  server.isDeaf = { device, frame in
    if device === phone, case .change = frame {
      told += 1
    }
    return false
  }
  try server.restart(phone)
  let chat = phone.link?.drainChat(bytes: 1000).chat
  #expect(phone.link?.send(chat: chatFrame) == false && chat?.state == .connecting && chat?.memo == nil && phone.ring.lets(studio.id))
  // Nor does it hear who's in this one, or whom its person takes off meanwhile.
  #expect(told == 0 && phone.ring.book?.number ?? 0 > 0)
  #expect(phone.link?.decide(travel.id, .remove) == true && !phone.ring.lets(travel.id))
  server.settle()
  #expect(told == 0 && studio.ring.lets(travel.id))
  server.says = { [$1] }
  server.tellAll()
  #expect(phone.link?.send(chat: chatFrame) == true && told == 1 && !studio.ring.lets(travel.id))
}

private let chatFrame = #"{"type":"chat"}"#

/// Its only Mac was taken off while its app was closed, and with that Mac the note that let it in: the server tells it that much all the same.
@Test func aPhoneWhoseOnlyMacIsOutHearsOfIt() {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(travel, phone)
  server.turnOff(phone)
  #expect(server.takeOff(travel, by: studio) && !server.lists(phone.id))
  server.turnOn(phone)
  #expect(phone.ring.ended == [travel.id] && phone.ring.book?.members.map(\.id) == [studio.id] && !server.lists(phone.id))
}

/// A stolen Mac names a server of the thief's too, and tells the iPhone there of an account in which the person's own Mac was taken off.
@Test func whatAnotherServerTellsEndsNoPairingHere() {
  let (studio, thiefs) = (TestDevice("Studio Mac"), AccountServer())
  let (stolen, phone) = (TestDevice("Old MacBook"), TestDevice("iPhone", kind: .phone))
  phone.isBeside = true
  phone.elsewhere = [ServerLink.Peer(id: studio.id, name: studio.name, publicKey: studio.key, grants: [UUID()], expiresAt: Int64.max)]
  stolen.memo.change { $0.begin(AccountBook(first: stolen.device(), gone: [studio.id])) }
  thiefs.begin(stolen)
  thiefs.pair(stolen, phone)
  #expect(stolen.ring.book?.gone == [studio.id] && phone.link?.currentBook?.id == stolen.ring.book?.id && phone.link?.endedMacs == [])
}

/// Whoever runs the server can pass on a message once more, such as the one in which a Mac told an iPhone who's in an account that's over, just as the
/// phone waits for that Mac to say who's in the new one.
@Test func anOldWordIsNoAnswer() async throws {
  let (server, studio, stolen) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(studio, phone)
  let old = server.passed.filter { $0.from == studio.id && $0.to == phone.id }
  // Signed out by the thief there's nothing to take off, so its person begins anew.
  server.leave(stolen)
  let at = try #require(studio.paired[phone.id]) + 1
  server.leave(studio)
  server.turnOff(phone)
  await server.startOver(studio)
  (studio.paired[phone.id], phone.paired[studio.id]) = (at, at)
  server.trust(studio)
  server.settle()
  server.turnOff(studio)
  server.turnOn(phone)
  let before = phone.ring.known?.head
  #expect(!old.isEmpty && phone.ring.waits(for: studio.id) && server.isIn(phone))
  old.forEach { phone.pipe?.deliver(.envelope($0)) }
  server.settle()
  #expect(phone.ring.waits(for: studio.id) && phone.ring.known?.head == before && !server.isRestless)
  server.turnOn(studio)
  #expect(phone.ring.book?.head == studio.ring.book?.head && !phone.ring.lets(stolen.id) && server.faults() == [])
}

/// A Mac started again between an iPhone's question and its answer, which nobody has any more.
@Test func aPhoneAsksOnceMoreWhenItsMacForgot() throws {
  let (server, studio, _) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.isDeaf = { device, frame in
    if device === studio, case .envelope = frame {
      true
    } else {
      false
    }
  }
  server.pair(studio, phone)
  #expect(phone.ring.book == nil)
  server.isDeaf = { _, _ in false }
  try server.restart(studio)
  #expect(phone.ring.book?.head == studio.ring.book?.head && server.faults() == [])
}

/// A Mac was away for more changes than the server keeps. It can't know whether somebody was taken off, so it locks nothing.
@Test func whoeverMissedTooMuchSaysSo() throws {
  let (server, studio, travel) = household()
  let book = try #require(travel.ring.book)
  server.turnOff(travel)
  let known = try #require(studio.ring.known)
  server.books[book.id] = try .init(first: book.number + 2, changes: [flipped(known.change(.takeOff([UUID()]), by: studio.identity))])
  server.turnOn(travel)
  let devices = try #require(travel.link.flatMap(ServerPath.account)).devices
  #expect(devices.first(where: \.thisDevice)?.counts == nil && travel.ring.seals == nil && studio.ring.seals != nil && travel.link?.decide(studio.id, .remove) == true)
  #expect(try #require(studio.link.flatMap(ServerPath.account)).devices.first(where: \.thisDevice)?.counts == true)
}

/// A stolen Mac made more changes than the server keeps while an iPhone's app was closed, and was taken off then. The iPhone can't know that, whether the
/// server still lets it in or not: so it locks nothing and says so, and goes by the Mac that its person pairs it with again.
@Test func aPhoneThatMissedTooMuchIsPairedAgain() throws {
  for isIn in [true, false] {
    let (server, studio, travel) = household()
    let phone = TestDevice("iPhone", kind: .phone)
    server.pair(travel, phone)
    if isIn {
      server.pair(studio, phone)
    }
    server.turnOff(phone)
    #expect(server.letIn(TestDevice("Old Mac"), by: travel) && server.takeOff(travel, by: studio))
    let book = try #require(studio.ring.book), kept = try #require(server.books[book.id])
    server.books[book.id] = .init(first: kept.last, changes: kept.changes.suffix(1))
    server.turnOn(phone)
    #expect(phone.ring.isCutOff && phone.ring.seals == nil && phone.ring.lets(travel.id) && phone.ring.needsPairing, "\(isIn)")
    server.pair(studio, phone)
    server.turnOn(phone)
    #expect(phone.ring.ended == [travel.id] && phone.ring.book?.head == studio.ring.book?.head && phone.ring.seals == studio.ring.seals, "\(isIn)")
    #expect(!phone.ring.needsPairing && phone.ring.moved.isEmpty && server.faults() == [], "\(isIn)")
  }
}

/// Its account's server has another name by now, or another key, with all that it kept. Its Macs name the new one, and the iPhone goes there once its person
/// pairs it with one of them again; not before, as whoever has one of them could name a server of their own.
@Test func aPhoneGoesWhereItsServerIsNow() throws {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(travel, phone)
  server.pair(studio, phone)
  let here = try #require(phone.ring.home), old = MemoRing.Home(host: "old.example.com", pin: "00", account: here.account)
  phone.memo.change { $0.home = old }
  try server.restart(phone)
  #expect(server.letIn(TestDevice("New Mac"), by: travel) && phone.ring.book?.head == studio.ring.book?.head)
  #expect(phone.ring.home == old && server.isIn(phone))
  server.pair(studio, phone)
  #expect(phone.ring.home == here && !phone.ring.waits(for: studio.id) && server.isIn(phone) && server.faults() == [])
}

/// A Mac took an iPhone off, which the account's book doesn't have yet, and its person paired the two again: the old wish isn't said to the server once more.
@Test func aPhonePairedAgainStaysOnTheServersList() throws {
  for isAlone in [true, false] {
    let (server, studio, travel) = household()
    let phone = TestDevice("iPhone", kind: .phone)
    server.pair(travel, phone)
    server.pair(studio, phone)
    server.isDeaf = { device, frame in
      if device === studio, case .change = frame {
        true
      } else {
        false
      }
    }
    #expect(server.takeOff(phone, by: studio) && !server.isIn(phone))
    if isAlone {
      server.turnOff(travel)
    }
    server.pair(studio, phone)
    #expect(server.lists(phone.id) && studio.ring.steps.count == 2)
    server.isDeaf = { _, _ in false }
    try server.restart(studio)
    #expect(server.lists(phone.id) && studio.ring.steps.isEmpty && server.faults() == [])
    if !isAlone {
      // The other Mac may have had the server take it off in between, as it was out for a moment: it comes again by itself.
      server.turnOn(phone)
    }
    #expect(phone.ring.book?.member(phone.id)?.by == [studio.id] && server.isIn(phone) && server.faults() == [], "\(isAlone)")
    server.turnOn(travel)
    #expect(travel.paired[phone.id] == nil && server.lists(phone.id) && server.faults() == [], "\(isAlone)")
  }
}

/// A Mac that was in the account before asks to join again. Until it's told who's in it counts nobody by what it knew, and locks nothing.
@Test func whoeverAsksToJoinAgainWaitsForTheBook() throws {
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio))
  server.leave(old)
  server.steal(travel)
  #expect(server.takeOff(travel, by: studio))
  server.shows = [travel]
  server.says = { device, frame in
    guard device === old else { return [frame] }
    return switch frame {
    case let .exchange(_, document):
      if case .book = ApprovalStep.read(document) {
        []
      } else {
        [frame]
      }
    case .change, .changes, .envelope: []
    default: [frame]
    }
  }
  _ = server.letIn(old, by: studio)
  #expect(server.isComputer(old.id) && old.link?.currentBook == nil && old.link?.currentMembers.isEmpty == true && old.link?.currentComputers.isEmpty == true)
  #expect(old.ring.seals == nil && old.link?.drainChat(bytes: 0).chat.memo == nil)
  let told = try #require(old.link.flatMap(ServerPath.account))
  #expect(told.hasBook == true && told.devices.allSatisfy { $0.counts == nil })
  // Nor does it take anyone off, which only the server would hear.
  #expect(old.link?.decide(studio.id, .remove) == false && server.isComputer(studio.id))
  server.says = { [$1] }
  server.shows = []
  server.turnOff(old)
  server.turnOn(old)
  #expect(server.faults() == [] && !old.ring.lets(travel.id) && old.ring.seals.map(server.read.contains) == false)
}

/// Whoever runs a task host may run the server too, which ignores that it was taken off: on the Mac where its person did that it's out all the same.
@Test func aHostIsOutWhereItWasTakenOff() {
  let (server, studio, _) = household()
  let (cloud, old) = (TestDevice("Cloud host", kind: .host), TestDevice("Old Mac"))
  #expect(server.letIn(cloud, by: studio) && studio.link?.currentComputers.contains(cloud.id) == true && studio.link?.currentFellows.contains(cloud.id) == true)
  #expect(server.letIn(old, by: studio) && cloud.ring.book?.head == studio.ring.book?.head)
  // It says how far it knows the book, so a server that keeps a removal from it by telling it something else is found out.
  server.says = { device, frame in
    if device === cloud, case let .change(book, number, change) = frame {
      [.change(book: book, number: number, change: flipped(change))]
    } else {
      [frame]
    }
  }
  #expect(server.takeOff(old, by: studio) && cloud.ring.book?.member(old.id) != nil && studio.ring.disagrees(cloud.id) && studio.link?.currentFellows.contains(cloud.id) == false)
  server.says = { [$1] }
  server.isDeaf = { device, _ in device === studio }
  #expect(server.takeOff(cloud, by: studio) && server.isComputer(cloud.id))
  #expect(studio.link?.currentComputers.contains(cloud.id) == false && studio.link?.currentFellows.contains(cloud.id) == false)
  #expect(studio.link.flatMap(ServerPath.account)?.devices.first { $0.deviceID == cloud.id }?.counts == false)
}

/// An iPhone goes by no address of a Mac that was taken off, until that one is let in again.
@Test func aPhoneKnowsWhichOfItsMacsAreOut() {
  let (server, studio, travel) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(travel, phone)
  server.pair(studio, phone)
  #expect(server.takeOff(travel, by: studio))
  #expect(phone.link?.endedMacs == [travel.id] && phone.ring.lets(studio.id) && !phone.ring.lets(travel.id) && server.faults() == [])
  #expect(phone.link?.currentPeers == [studio.id])
  #expect(server.letIn(travel, by: studio) && phone.link?.endedMacs == [] && server.faults() == [])

  // Nor by any of a task host that isn't in the account, or not any more.
  let (cloud, other) = (TestDevice("Cloud host", kind: .host), TestDevice("Cloud host", kind: .host))
  #expect(server.letIn(cloud, by: studio))
  func trusts(_ hosts: [TestDevice]) {
    phone.link?.trust([studio, travel].map { .init(id: $0.id, name: $0.name, publicKey: $0.key, grants: [], expiresAt: Int64.max) }
      + hosts.map { .init(id: $0.id, name: $0.name, publicKey: $0.key, grants: [], expiresAt: Int64.max, isHost: true) })
    server.settle()
  }
  trusts([cloud, other])
  #expect(phone.link?.endedMacs == [other.id] && phone.link?.currentPeers == [studio.id, travel.id, cloud.id])
  #expect(server.takeOff(cloud, by: studio) && phone.link?.endedMacs == [cloud.id, other.id] && phone.link?.currentPeers == [studio.id, travel.id])
}

/// An iPhone that lost what it knew asks its Mac, which has told it everything before.
@Test func aPhoneWithoutTheBookAsksForIt() {
  let (server, studio, _) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  server.pair(studio, phone)
  server.turnOff(phone)
  phone.memo = MemoKeeper()
  server.turnOn(phone)
  #expect(phone.ring.book?.head == studio.ring.book?.head && server.faults() == [])
}

/// Its Mac may tell an iPhone who's in before iCloud tells it which device is the account's first one.
@Test func aPhoneAsksAgainOnceItKnowsTheFirstDevice() throws {
  let (server, studio, _) = household()
  let phone = TestDevice("iPhone", kind: .phone)
  phone.isRootLate = true
  server.pair(studio, phone)
  #expect(phone.link?.currentRoot == nil && phone.ring.book == nil)
  try phone.link?.update(root: #require(studio.link?.currentRoot))
  server.settle()
  #expect(phone.ring.book?.head == studio.ring.book?.head && server.faults() == [])
}

/// Whoever runs the server can keep the book from a Mac that's let in, and list whoever was taken off, with the papers of that time.
@Test func aMacWithoutTheBookCountsNobody() {
  let (server, studio, travel) = household()
  server.steal(travel)
  #expect(server.takeOff(travel, by: studio))
  server.shows = [travel]
  let new = TestDevice("New Mac")
  server.says = { device, frame in
    guard device === new else { return [frame] }
    return switch frame {
    case let .exchange(_, document):
      if case .book = ApprovalStep.read(document) {
        []
      } else {
        [frame]
      }
    case .envelope: []
    default: [frame]
    }
  }
  _ = server.letIn(new, by: studio)
  #expect(server.isComputer(new.id) && new.ring.book == nil && new.link?.currentRoot == nil)
  #expect(new.link?.currentMembers.isEmpty == true && new.link?.currentComputers.isEmpty == true)
  #expect(!new.ring.lets(travel.id) && new.link?.currentFellows.contains(travel.id) != true)
  // Settings shows no digits of its own making: it says that this Mac knows of nobody.
  server.says = { [$1] }
  server.shows = []
  server.turnOff(new)
  server.turnOn(new)
  #expect(server.faults() == [] && new.ring.book != nil)
}

/// Whoever runs the server can call a Mac an iPhone, or something else: what it is, and who let it in, its account's book says.
@Test func settingsCallsEachDeviceWhatTheBookDoes() {
  let (server, studio, travel) = household()
  server.says = { device, frame in
    guard device === studio, case let .account(real) = frame else { return [frame] }
    let devices = real.devices.map { $0.deviceID == travel.id ? ServerAccount.Device(deviceID: $0.deviceID, name: "iPhone", kind: .phone, joinedAt: 1) : $0 }
    return [.account(ServerAccount(email: real.email, admin: false, rootID: real.rootID, waiting: [], devices: devices, entries: real.entries, removed: []))]
  }
  server.tellAll()
  let told = studio.link.flatMap(ServerPath.account)?.devices.first { $0.deviceID == travel.id }
  #expect(told?.name == "Travel Mac" && told?.kind == .mac && told?.approvedBy == "Studio Mac" && told?.letInBy == [studio.id] && told?.counts == true)
  // It can leave one out, which still counts: that's said too.
  server.says = { device, frame in
    guard device === studio, case let .account(real) = frame else { return [frame] }
    return [.account(ServerAccount(email: real.email, admin: false, rootID: real.rootID, waiting: [], devices: real.devices.filter { $0.deviceID != travel.id }, entries: [], removed: []))]
  }
  server.tellAll()
  let left = studio.link.flatMap(ServerPath.account)?.devices.first { $0.deviceID == travel.id }
  #expect(left?.name == "Travel Mac" && left?.kind == .mac && left?.hidden == true && left?.counts == true)
}

/// A server can keep a removal from a host by saying nothing at all. Settings then tells from what the host last said that it didn't hear of it.
@Test func settingsSaysWhoDidntHearOfARemoval() {
  let (server, studio, _) = household()
  let (cloud, old) = (TestDevice("Cloud host", kind: .host), TestDevice("Old Mac"))
  #expect(server.letIn(cloud, by: studio) && server.letIn(old, by: studio))
  func late() -> [UUID] {
    studio.link.flatMap(ServerPath.account)?.devices.filter { $0.late == true }.map(\.deviceID) ?? []
  }
  #expect(late() == [])
  server.says = { device, frame in
    guard device === cloud else { return [frame] }
    return switch frame {
    case .change: []
    case let .changes(book, after, _, _): [.changes(book: book, after: after, last: after, changes: [])]
    default: [frame]
    }
  }
  #expect(server.takeOff(old, by: studio) && cloud.ring.book?.member(old.id) != nil && late() == [cloud.id])
  server.says = { [$1] }
  server.turnOff(cloud)
  server.turnOn(cloud)
  #expect(cloud.ring.book?.member(old.id) == nil && late() == [])
}

/// The person's first Mac isn't there any more: the others go on, let others in, and let that one in again.
@Test func anAccountGoesOnWithoutItsFirstMac() {
  let (server, studio, travel) = household()
  let (old, new) = (TestDevice("Old Mac"), TestDevice("New Mac"))
  #expect(server.letIn(old, by: studio) && server.takeOff(studio, by: travel) && server.letIn(new, by: old))
  #expect(server.faults() == [] && new.ring.book?.members.map(\.id) == [travel.id, old.id, new.id] && new.link?.currentRoot?.id == studio.id)
  #expect(server.letIn(studio, by: new) && server.faults() == [] && studio.ring.book?.members.count == 4)
}

@Test func whoeverStartsTheAccountOverHasABookOfItsOwn() async {
  let (server, studio, travel) = household()
  let (key, book) = (studio.ring.seals, studio.ring.book?.id), new = TestDevice("New Mac")
  server.steal(travel)
  await server.startOver(new)
  #expect(new.ring.book?.id != book && new.ring.book?.members.map(\.id) == [new.id] && server.rootID == new.id && !server.isComputer(studio.id))
  // One of the old ones is let in to the new one. What it locks with now, nobody from before knows.
  #expect(server.letIn(studio, by: new) && server.faults() == [] && studio.ring.book?.id == new.ring.book?.id)
  #expect(studio.ring.seals != key && studio.ring.seals.map(server.read.contains) == false && studio.ring.keys.contains { $0.key == key })
}

/// The server started the account over, and its answer got lost. An old device had begun to compare digits with the one that did, which makes
/// that one wait for a word of the account's others: but there are none.
@Test func whoeverStartedOverIsTheFirstOneWhenTheAnswerGotLost() async throws {
  let (server, studio, travel) = household()
  let new = TestDevice("New Mac")
  server.says = { device, frame in
    guard device === new, server.rootID == new.id else { return [frame] }
    return []
  }
  await server.startOver(new, before: { #expect(studio.link?.compare(new.id) == true) })
  #expect(server.rootID == new.id && new.link?.currentRoot == nil)
  server.says = { [$1] }
  server.connections[new.id]?.pipe.end(1006)
  for _ in 0 ..< 200 where new.link?.currentRoot == nil {
    try await Task.sleep(for: .milliseconds(20))
    server.settle()
  }
  #expect(new.link?.currentRoot?.id == new.id && new.ring.book?.members.map(\.id) == [new.id])
  #expect(server.letIn(travel, by: new) && server.faults() == [])
}

/// The word that names the account's first device, and who's in, is sent once, as the next one is let in. When that one's connection breaks right
/// then, it asks for it again once it's in.
@Test func theAccountsWordComesAgainWhenItGotLost() {
  let (server, studio, travel) = (AccountServer(), TestDevice("Studio Mac"), TestDevice("Travel Mac"))
  server.begin(studio)
  var lost = 0
  server.says = { device, frame in
    guard device === travel, lost < 2, case let .exchange(_, document) = frame else { return [frame] }
    switch ApprovalStep.read(document) {
    case .book, .approved:
      lost += 1
      return []
    default: return [frame]
    }
  }
  #expect(server.letIn(travel, by: studio) && lost == 2)
  #expect(travel.link?.currentRoot?.id == studio.id && server.faults() == [])
}

/// An app compares anew with whoever waits and has no digits to show: not with one that its person just let in, which the server has yet to hear.
@Test func oneThatIsBeingLetInIsNotComparedAnew() {
  let (server, studio, travel) = household()
  let new = TestDevice("New Mac")
  var compared: Bool?
  #expect(server.letIn(new, by: studio, after: { compared = studio.link?.compare(new.id) }) && compared == true)
  #expect(new.ring.book?.head == studio.ring.book?.head && studio.link?.compared(new.id) == nil && server.faults() == [] && travel.ring.lets(new.id))
}

/// The connection breaks as a Mac's person lets one in, and once more as that one says that the digits match, the next time: it says so again.
@Test func whoeverWaitsSaysAgainThatTheDigitsMatch() throws {
  let (server, studio, _) = household()
  let new = TestDevice("New Mac")
  // The server never hears that it's let in, though the new one hears that from the Mac.
  #expect(!server.letIn(new, by: studio, before: {
    server.isDeaf = { one, frame in
      if one === studio, case .decide = frame {
        true
      } else {
        false
      }
    }
  }))
  #expect(new.link?.currentRoot?.id == studio.id)
  server.isDeaf = { _, _ in false }
  server.turnOff(studio)
  server.turnOn(studio)
  var isLost = false
  server.says = { device, frame in
    guard device === studio, !isLost, case let .exchange(_, document) = frame, case .confirmed = ApprovalStep.read(document) else { return [frame] }
    isLost = true
    return []
  }
  for _ in 0 ..< 2 {
    #expect(studio.link?.compare(new.id) == true)
    server.settle()
    let digits = try #require(studio.link?.compared(new.id)?.digits)
    #expect(new.link?.confirm(digits: digits) == true)
    server.settle()
    server.turnOff(new)
    server.turnOn(new)
  }
  #expect(isLost && studio.link?.compared(new.id)?.confirmed == true)
}

/// Whoever asks to join may be asleep as it's let in, and the Mac that let it in may start again before the other one is back.
@Test func oneThatWasAwayAsItWasLetInHearsOfTheAccountLater() throws {
  let (server, studio, _) = household()
  let new = TestDevice("New Mac")
  _ = server.letIn(new, by: studio, before: { server.turnOff(new) })
  try server.restart(studio)
  #expect(server.isComputer(new.id) && new.ring.book == nil && studio.ring.answered[new.id] != nil)
  server.turnOn(new)
  #expect(new.link?.currentRoot?.id == studio.id && server.faults() == [] && studio.ring.hasAll(new.id) && new.ring.hasAll(studio.id))
}

/// One that's let in again goes on by the book it has from before, until the Mac that let it in is back and tells it who's in. Then it begins
/// anew, and the others tell it the keys once more.
@Test func oneThatBeginsAnewIsToldTheKeysAgain() {
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac")
  #expect(server.letIn(old, by: studio) && server.takeOff(travel, by: studio))
  _ = server.letIn(travel, by: old, before: { server.turnOff(travel) })
  server.turnOff(old)
  server.turnOn(travel)
  #expect(travel.link?.currentRoot == nil && travel.ring.hasAll(studio.id) && studio.ring.hasAll(travel.id))
  // It's gone again before it passes anything on between the two.
  server.isDeaf = { one, frame in
    if one === old, case .envelope = frame {
      true
    } else {
      false
    }
  }
  server.turnOn(old)
  #expect(travel.ring.seals.map { key in studio.ring.keys.contains { $0.key == key } } == true && studio.ring.hasAll(travel.id))
  server.isDeaf = { _, _ in false }
  server.turnOff(old)
  server.turnOn(old)
  #expect(travel.link?.currentRoot?.id == studio.id && server.faults() == [])
}

/// A device that its person compared digits with tells it who's in, but one that shows digits has yet to be that one: whoever runs the server can
/// have a device of theirs compare with whoever waits.
@Test func nobodySaysWhoIsInBeforeTheDigitsMatch() throws {
  let (server, theirs, new) = (AccountServer(), TestDevice("Theirs"), TestDevice("New Mac"))
  server.begin(theirs)
  // It waits still, as the server never heard that it's let in, and compares anew.
  #expect(!server.letIn(new, by: theirs, before: { server.isDeaf = { one, _ in one === theirs } }))
  server.isDeaf = { _, _ in false }
  server.turnOff(theirs)
  server.turnOn(theirs)
  let link = try #require(new.link)
  #expect(theirs.link?.compare(new.id) == true)
  server.settle()
  let (comparison, root) = try (#require(link.currentAsked.first?.comparison), #require(theirs.link?.currentRoot))
  var book = try AccountBook(first: theirs.device())
  try book.follow(book.change(.letIn(new.device()), by: theirs.identity))
  let told = try ApprovalStep.book(ToldBook(deviceID: new.id, comparison: comparison, root: root, book: book).signed(by: theirs.identity)).document()
  let word = ServerFrame.exchange(deviceID: theirs.id, document: told), before = new.ring.book?.id
  server.connections[new.id]?.pipe.deliver(word)
  server.settle()
  #expect(new.ring.book?.id == before && before != book.id)
  #expect(link.confirm(digits: link.comparisons[0].digits))
  server.connections[new.id]?.pipe.deliver(word)
  server.settle()
  #expect(new.ring.book?.id == book.id)
}

/// Whoever runs the server can show a Mac what was said as it was let in an earlier time, when somebody was in who's out now, or to an account that
/// its person started over since.
@Test func whatWasSaidInAnotherComparisonDoesntCount() async {
  let (server, studio, travel) = household()
  let new = TestDevice("New Mac")
  func isWord(_ frame: ServerFrame) -> Bool {
    guard case let .exchange(_, document) = frame else { return false }
    return switch ApprovalStep.read(document) {
    case .book, .approved: true
    default: false
    }
  }
  var said: [ServerFrame] = []
  server.says = { device, frame in
    if device === new, isWord(frame) {
      said.append(frame)
    }
    return [frame]
  }
  #expect(server.letIn(new, by: studio) && said.count == 2)
  server.leave(new)
  #expect(server.takeOff(travel, by: studio))
  server.says = { device, frame in
    device === new && isWord(frame) && !said.isEmpty ? [said.removeFirst()] : [frame]
  }
  #expect(server.letIn(new, by: studio) && said.isEmpty)
  // It hears that again by this comparison once it's in, as nothing else says who is.
  #expect(new.link?.currentRoot?.id == studio.id && new.ring.book?.head == studio.ring.book?.head && !new.ring.lets(travel.id) && server.faults() == [])

  server.says = { device, frame in
    if device === new, isWord(frame) {
      said.append(frame)
    }
    return [frame]
  }
  server.leave(new)
  #expect(server.letIn(travel, by: studio) && server.letIn(new, by: studio) && said.count == 2 && new.ring.lets(travel.id))
  for one in [new, travel, studio] {
    server.leave(one)
  }
  await server.startOver(studio)
  server.says = { device, frame in
    device === new && isWord(frame) && !said.isEmpty ? [said.removeFirst()] : [frame]
  }
  #expect(server.letIn(new, by: studio) && said.isEmpty && !new.ring.lets(travel.id) && new.ring.book?.head == studio.ring.book?.head && server.faults() == [])
}

/// The connection breaks right after a Mac's person let one in, or took one off: what the server didn't hear goes again.
@Test func whatABreakCutOffIsDoneOnceTheMacIsBack() {
  let (server, studio, travel) = household()
  let new = TestDevice("New Mac")
  // The server has the change of the book, and the Mac never hears that.
  server.says = { device, frame in
    guard device === studio else { return [frame] }
    return switch frame {
    case .change, .changes: []
    default: [frame]
    }
  }
  #expect(!server.letIn(new, by: studio) && server.books.values.first?.last == 2)
  server.says = { [$1] }
  server.turnOff(studio)
  server.turnOn(studio)
  #expect(studio.ring.book?.member(new.id) != nil && !server.isComputer(new.id))
  #expect(server.letIn(new, by: studio) && server.faults() == [])

  // Neither the removal nor the change got through.
  server.isDeaf = { one, _ in one === studio }
  #expect(server.takeOff(travel, by: studio) && !studio.ring.lets(travel.id) && server.isComputer(travel.id))
  server.isDeaf = { _, _ in false }
  server.turnOff(studio)
  server.turnOn(studio)
  #expect(!server.isComputer(travel.id) && studio.ring.steps.isEmpty && server.faults() == [])
}

/// A server that was set back a little, or to when it knew nothing of the account's book, hears the rest from the devices. In between, what they
/// still have wouldn't fit: so whoever sets one back keeps its books.
@Test(arguments: [0, 70]) func aServerThatWasSetBackHearsTheRest(keeps: Int) throws {
  let (server, studio, travel) = household()
  let (old, phone) = (TestDevice("Old Mac"), TestDevice("iPhone", kind: .phone))
  #expect(server.letIn(old, by: travel))
  let id = try #require(studio.ring.book?.id)
  server.turnOff(old)
  for _ in 0 ..< 40 {
    server.pair(travel, phone)
    server.unpair(travel, phone)
  }
  server.books[id] = keeps == 0 ? nil : .init(first: 1, changes: Array(server.books[id]?.changes.prefix(keeps) ?? []))
  for mac in [studio, travel] {
    try server.restart(mac)
  }
  let new = TestDevice("New Mac")
  #expect(server.letIn(new, by: studio) && server.books[id]?.last == studio.ring.book?.number && studio.ring.book?.number == 83)
  server.turnOn(old)
  // The server has as much of it as the others still had, which is enough for one that wasn't away for all of that.
  #expect(keeps == 0 ? server.books[id]?.first == 19 && old.ring.book?.number == 2 : server.faults() == [])
}

/// From before servers kept the accounts' books: a device gets in, and counts nobody, as only a book says who was taken off.
@Test func aServerWithoutBooksLetsDevicesInAsBefore() {
  let (server, studio, travel) = (AccountServer(), TestDevice("Studio Mac"), TestDevice("Travel Mac"))
  server.features = ["chat"]
  server.begin(studio)
  #expect(server.letIn(travel, by: studio) && studio.link?.hasBook == false)
  for mac in [studio, travel] {
    #expect(mac.link?.currentRoot?.id == studio.id && mac.link?.currentMembers.isEmpty == true && mac.ring.book == nil && mac.ring.seals != nil && !mac.ring.lets(travel.id))
  }
  // Once it does, the first Mac begins one, and its person lets the others in again.
  server.features = ["book", "chat"]
  for mac in [studio, travel] {
    server.turnOff(mac)
    server.turnOn(mac)
  }
  #expect(studio.ring.book?.members.map(\.id) == [studio.id] && !studio.ring.lets(travel.id) && shown(studio) == ["Studio Mac": true])
  #expect(server.takeOff(travel, by: studio) && server.letIn(travel, by: studio) && server.faults() == [])
  // Whoever runs it can say again that it keeps none. Then nobody is let in, as the others would never hear of that one.
  server.features = ["chat"]
  server.turnOff(studio)
  server.turnOn(studio)
  let new = TestDevice("New Mac")
  #expect(studio.link?.hasBook == false && studio.ring.lets(travel.id) && !server.letIn(new, by: studio) && !server.isComputer(new.id))
}

/// Whoever has as many devices as there's room for can still let the next one in, and takes no more after that.
@Test func aFullAccountsBookFitsInOneWord() throws {
  let (server, studio, travel) = (AccountServer(), TestDevice("Studio Mac"), TestDevice("Travel Mac"))
  server.begin(studio)
  let id = try #require(studio.ring.book?.id)
  let macs = (0 ..< 4).map { _ in TestDevice(String(repeating: "\u{1F469}", count: 15)) }, phones = (0 ..< 14).map { _ in TestDevice(String(repeating: "\u{1F469}", count: 15), kind: .phone) }
  func make(_ step: AccountChange.Step, by device: TestDevice) throws {
    let book = try #require(studio.ring.book)
    try server.hear(.change(book: id, number: book.number + 1, change: book.change(step, by: device.identity)), from: studio)
  }
  for mac in macs {
    try make(.letIn(mac.device()), by: studio)
  }
  for phone in phones {
    for mac in macs {
      try make(.letIn(phone.device()), by: mac)
    }
  }
  // As many as it names as gone.
  for _ in 0 ..< 70 {
    let gone = TestDevice("Mac")
    try make(.letIn(gone.device()), by: studio)
    try make(.takeOff([gone.id]), by: studio)
  }
  #expect(studio.ring.book?.members.count == 19 && studio.ring.book?.gone.count == 64)
  #expect(server.letIn(travel, by: studio) && travel.ring.book?.members.count == 20 && travel.ring.book?.head == studio.ring.book?.head)
  #expect(!server.letIn(TestDevice("Old Mac"), by: studio))
}

/// What happens at random, the same for each seed, though the devices' keys are others each time.
private struct Seeded: RandomNumberGenerator {
  var state: UInt64

  mutating func next() -> UInt64 {
    state &+= 0x9E37_79B9_7F4A_7C15
    var mixed = state
    mixed = (mixed ^ (mixed >> 30)) &* 0xBF58_476D_1CE4_E5B9
    mixed = (mixed ^ (mixed >> 27)) &* 0x94D0_49BB_1331_11EB
    return mixed ^ (mixed >> 31)
  }

  mutating func isLucky(_ chance: Double) -> Bool {
    Double.random(in: 0 ..< 1, using: &self) < chance
  }

  mutating func one(of devices: [TestDevice]) -> TestDevice {
    devices[Int.random(in: devices.indices, using: &self)]
  }
}

/// Whatever happens in an account, and whoever sleeps meanwhile, its devices end up knowing the same, and whoever is out opens nothing new.
@Test(arguments: UInt64(0) ..< 12) func itsDevicesEndUpKnowingTheSame(seed: UInt64) throws {
  var random = Seeded(state: seed)
  let server = AccountServer(), macs = (0 ..< 4).map { TestDevice("Mac \($0)") }, phones = (0 ..< 2).map { TestDevice("iPhone \($0)", kind: .phone) }
  server.begin(macs[0])
  for _ in 0 ..< 16 {
    let isIn = macs.filter { $0.isOn && server.isComputer($0.id) }
    guard let mac = isIn.randomElement(using: &random), let phone = phones.randomElement(using: &random) else { break }
    let other = macs.filter { $0 !== mac && server.isComputer($0.id) }.randomElement(using: &random)
    switch Int.random(in: 0 ..< 10, using: &random) {
    case 0 ... 2: _ = macs.first { !server.isComputer($0.id) }.map { server.letIn($0, by: random.isLucky(0.3) && server.isIn(phone) ? phone : mac) }
    case 3: _ = other.map { server.takeOff($0, by: mac) }
    case 4, 5: server.pair(mac, phone)
    case 6: server.unpair(mac, phone)
    case 7: server.takeOff(phone, by: mac)
    case 8: other.map { $0.isOn ? server.turnOff($0) : server.turnOn($0) }
    case 9 where isIn.count > 1 && random.isLucky(0.5): server.leave(mac)
    default: try server.restart(mac)
    }
  }
  server.turnAllOn()
  #expect(server.faults() == [])
}

/// Whoever has one of the person's Macs, and runs the server too, tries whatever they like, before and after the person takes that Mac off with
/// all that it let in. Whoever heard of that counts none of theirs, and locks with no key that they ever got to read.
@Test(arguments: UInt64(0) ..< 12) func nobodyGetsBackInWhateverTheyTry(seed: UInt64) throws {
  var random = Seeded(state: seed)
  let (server, studio, travel) = household()
  let old = TestDevice("Old Mac"), phone = TestDevice("iPhone", kind: .phone), made = (0 ..< 4).map { TestDevice("Theirs \($0)", kind: $0 == 3 ? .phone : .mac) }
  server.pair(studio, phone)
  #expect(server.letIn(old, by: travel))
  server.pair(old, phone)
  server.steal(travel)
  made.forEach { server.thieves[$0.id] = $0 }
  let theirs = [travel] + made, honest = [studio, old, phone], id = try #require(studio.ring.book?.id)
  var hidden: Set<UUID> = []
  server.says = { device, frame in
    if case .change = frame, hidden.contains(device.id) {
      []
    } else {
      [frame]
    }
  }
  // What one of theirs signs for this place in the book, or something that nobody can read.
  func change(of book: AccountBook) throws -> SignedChange {
    let step: AccountChange.Step = switch Int.random(in: 0 ..< 6, using: &random) {
    case 0 ... 2: .letIn(random.one(of: theirs).device())
    case 3: .letIn(random.one(of: honest).device(key: travel.key))
    case 4: .takeOff((honest + theirs).filter { _ in random.isLucky(0.3) }.map(\.id))
    default: .unpair(phone.id)
    }
    let change = try book.change(step, by: random.one(of: theirs).identity)
    return random.isLucky(0.8) ? change : random.isLucky(0.5) ? flipped(change) : .init(payload: Data([1]), signature: change.signature)
  }
  func attack() throws {
    let to = random.one(of: honest)
    guard let book = to.ring.book, let pipe = server.connections[to.id]?.pipe else { return }
    switch Int.random(in: 0 ..< 8, using: &random) {
    case 0 ... 2:
      let changes = server.books[id]?.changes ?? []
      try server.hear(.change(book: id, number: changes.count + 1, change: change(of: changes.reduce(into: first) { $0.follow($1) })), from: travel)
    case 3: try pipe.deliver(.changes(book: id, after: book.number, last: book.number + 1, changes: [change(of: book)]))
    case 4, 5:
      let key = Memo.newKey(), from = random.one(of: theirs)
      server.read.insert(key)
      try server.tell(to, MemoKeys(from: from.id, to: to.id, book: id, number: book.number, head: book.head, keys: [.init(key: key, round: random.isLucky(0.5) ? .max : book.round)]), by: from)
    case 6: hidden.formSymmetricDifference([to.id])
    default:
      if to !== phone {
        try server.restart(to)
      }
    }
    server.settle()
  }
  let first = try #require(server.first)
  for _ in 0 ..< Int.random(in: 0 ... 8, using: &random) {
    try attack()
  }
  guard let mac = [studio, old].first(where: { $0.ring.book?.member($0.id) != nil && server.connections[$0.id]?.isIn == true }) else { return }
  let strangers = mac.ring.book?.members.map(\.id).filter { one in made.contains { $0.id == one } } ?? []
  #expect(server.takeOff(travel, by: mac, also: strangers))
  let removed = mac.ring.book?.number ?? 0
  for _ in 0 ..< 10 {
    for device in honest {
      guard let book = device.ring.book, device === mac || mac.ring.steps.isEmpty && book.number >= removed && mac.ring.book?.head(at: book.number) == book.head else { continue }
      #expect(theirs.allSatisfy { !device.ring.lets($0.id) } && device.ring.seals.map(server.read.contains) != true, "\(device.name)")
    }
    try attack()
  }
}
