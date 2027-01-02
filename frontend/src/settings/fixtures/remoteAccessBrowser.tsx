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
import { flushSync } from 'react-dom';
import type { RemoteDevice, RemoteServerStatus } from '@shifting/remote/contracts';
import type { CompanionBridge, CompanionView } from '../../companion/contracts';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, changeInput, element, settle, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import RemoteAccessPage from '../RemoteAccessPage';
import '../../index.css';
import '../../css/settings-window.css';

const TAKEN = '7c9e6679-7425-40de-944b-e07fc1f90ae9';

export async function run(): Promise<{ name: string }[]> {
  let value: CompanionView = { enabled: false, availability: 'disabled', macName: null, invitation: null, pendingPhone: null,
    phones: [], localNetworkDenied: false, lastSyncedAt: null, contentBytes: null, message: null };
  let receive: ((next: CompanionView) => void) | undefined;
  let approvals = 0;
  let revokes = 0;
  let server: RemoteServerStatus | null = null;
  /** How often the server was read, and what the next reading waits for. */
  let reads = 0, reading = Promise.resolve();
  const decided: string[] = [];
  const renames: string[] = [];
  let refused: string | null = null;
  let checks = 0;
  let finishCheck: ((next: CompanionView) => void) | undefined, failCheck: ((failure: Error) => void) | undefined;
  // What main does before it has a change, and the iCloud sync its answer waits for after that. It makes one change after the other.
  let before = Promise.resolve(), sync = Promise.resolve(), last: Promise<unknown> = Promise.resolve();
  const inTurn = (change: () => Promise<CompanionView>) => { const next = last.then(change); last = next; return next; };
  const publish = (change: Partial<CompanionView>) => { value = { ...value, ...change }; receive?.(value); return value; };
  const bridge: CompanionBridge = {
    readCompanion: async () => value,
    checkCompanion: () => new Promise((resolve, reject) => { checks++; finishCheck = resolve; failCheck = reject; }),
    enableCompanion: name => inTurn(async () => { await before; return publish({ enabled: true, macName: name, availability: 'ready' }); }),
    // What goes wrong comes back as a view, as from main.
    renameCompanion: name => inTurn(async () => {
      renames.push(name); await before;
      publish(refused === null ? { macName: name, message: null } : { availability: 'error', message: refused });
      await sync; return value;
    }),
    disableCompanion: async () => publish({ enabled: false, phones: [], invitation: null, pendingPhone: null }),
    createCompanionInvitation: async () => publish({ invitation: { invitationID: 'invitation', issuedAt: Date.now(), expiresAt: Date.now() + 300_000, code: '123456' } }),
    approveCompanion: async (invitationID, claimID) => {
      assert(invitationID === 'invitation' && claimID === 'claim', 'Approve keeps the displayed invitation and claim');
      approvals++;
      return publish({ phones: [{ grantID: 'grant', phoneID: 'phone', name: 'My iPhone', pairedAt: Date.now(), reachedAt: null, linked: false, onServer: false }], pendingPhone: null, invitation: null });
    },
    revokeCompanion: async () => {
      revokes++; await before;
      return publish(refused === null ? { phones: [], message: null } : { availability: 'error', message: refused });
    },
    renameCompanionPhone: async (grantID, name) => publish({ phones: value.phones.map(phone => phone.grantID === grantID ? { ...phone, name } : phone) }),
    openLocalNetworkPrivacy: async () => {},
    onCompanionChanged: callback => { receive = callback; return () => { receive = undefined; }; },
  };
  const remote = { getRemoteServer: async () => { await reading; reads++; return structuredClone(server); }, computerName: async () => 'Studio Mac', decideRemoteDevice: async (deviceID: string, choice: string, _digits?: string, also: string[] = []) => {
    decided.push([choice, deviceID, ...also].join(' '));
    if (refused !== null) throw new Error(refused);
    return server;
  } };
  window.bridge = { ...bridge, ...remote } as unknown as Bridge;
  const { root, dispose } = createFixtureRoot();
  const button = (text: string) => Array.from(document.querySelectorAll('button')).find(candidate => candidate.textContent === text);
  const toggle = () => document.querySelector<HTMLButtonElement>('[aria-label="Allow iPhone access"]');
  flushSync(() => root.render(<RemoteAccessPage />));
  try {
    await until(() => toggle() !== null, 'The access switch loads');
    assert(value.enabled === false && approvals === 0, 'Opening Settings grants no access');
    toggle()?.click();
    await until(() => button('Create code') !== undefined, 'Enabling shows pairing');
    button('Create code')?.click();
    await until(() => document.querySelector('output[aria-label="Six-digit pairing code"]')?.textContent === '123456', 'The six-digit code is ready to enter on the phone');
    assert(approvals === 0 && value.phones.length === 0, 'Creating an invitation does not approve a phone');
    publish({ pendingPhone: { invitationID: 'invitation', claimID: 'claim', name: 'My iPhone', fingerprint: '1234 abcd', expiresAt: Date.now() + 300_000 } });
    await until(() => button('Approve') !== undefined, 'The candidate needs explicit approval');
    const details = document.querySelector('details');
    assert(details !== null && !details.open, 'Its identity is folded away during normal approval');
    details.querySelector('summary')?.click();
    assert(details.open && details.textContent?.includes('1234 abcd'), 'The fingerprint is there for who wants to compare it');
    button('Approve')?.click();
    await until(() => value.phones.length === 1 && button('Remove') !== undefined, 'The approved phone is listed');
    assert(Number(approvals) === 1, 'Only the approval click grants access');
    assert(document.documentElement.scrollWidth <= window.innerWidth, 'Settings has no horizontal overflow');

    const field = element<HTMLInputElement>('input[aria-label="Mac name"]');
    const shown = () => field.value;
    assert(!field.disabled && shown() === 'My Mac', 'The Mac name stays editable with access on');
    changeInput(field, '  Studio Mac ');
    publish({ lastSyncedAt: Date.now() });
    await settle();
    assert(shown() === '  Studio Mac ', 'A sync while typing keeps the typed name');
    field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    await until(() => value.macName === 'Studio Mac' && shown() === 'Studio Mac' && !field.disabled, 'Enter saves the trimmed name');
    // The hidden Electron window dispatches no native focus events.
    field.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    assert(renames.join() === 'Studio Mac', 'Leaving an unchanged name saves nothing');
    changeInput(field, 'Desk Mac');
    field.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    await until(() => value.macName === 'Desk Mac' && renames.length === 2 && !field.disabled, 'Leaving the field saves a changed name');
    changeInput(field, ' ');
    field.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    assert(shown() === 'Desk Mac' && renames.length === 2 && document.querySelector('[role="alert"]') === null, 'An emptied Mac name goes back to the saved one');

    refused = 'The helper on this Mac stopped.';
    changeInput(field, 'Loft Mac');
    field.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await until(() => document.querySelector('[role="alert"] > span')?.textContent === 'Not saved. The helper on this Mac stopped.', 'A name that was not kept says why on its row');
    assert(document.querySelectorAll('[role="alert"]').length === 1 && field.closest('.setw-row')?.querySelector('[role="alert"]') !== null, 'and nowhere else');
    assert(shown() === 'Loft Mac' && value.macName === 'Desk Mac', 'where what was typed stays');
    refused = null;
    button('Try again')?.click();
    await until(() => value.macName === 'Loft Mac' && shown() === 'Loft Mac' && document.querySelector('[role="alert"]') === null, 'Another try gives it the name after all');
    publish({ availability: 'error', message: 'The helper on this Mac stopped.' }); await settle();
    assert(document.querySelector('.setw-error')?.textContent === 'The helper on this Mac stopped.', 'When the same goes wrong later on its own, the page says so');
    publish({ availability: 'ready', message: null }); await settle();

    const phoneName = () => element<HTMLInputElement>('input[aria-label="iPhone name"]');
    changeInput(phoneName(), '  Work iPhone ');
    phoneName().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    await until(() => value.phones[0]?.name === 'Work iPhone' && phoneName().value === 'Work iPhone' && !phoneName().disabled, 'The phone takes the name given here');
    const later = Promise.withResolvers<void>(), synced = Promise.withResolvers<void>();
    before = later.promise; sync = synced.promise;
    changeInput(field, 'Attic Mac');
    field.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await until(() => document.querySelector('[aria-label="Saving"]') !== null, 'A name that takes a while says so');
    changeInput(phoneName(), 'Old iPhone');
    phoneName().dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await until(() => value.phones[0]?.name === 'Old iPhone', 'Meanwhile a phone is renamed');
    later.resolve();
    await until(() => document.querySelector('[aria-label="Saving"]') === null, 'The Mac’s row still hears of its own name, before the sync is through');
    assert(shown() === 'Attic Mac', 'which it shows');
    before = Promise.resolve(); synced.resolve();
    changeInput(phoneName(), 'Work iPhone');
    phoneName().dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await until(() => value.phones[0]?.name === 'Work iPhone', 'The phone has its name back');
    changeInput(phoneName(), ' ');
    phoneName().dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    assert(phoneName().value === 'Work iPhone' && value.phones[0]?.name === 'Work iPhone', 'An emptied phone name goes back to the saved one');

    const read = Promise.withResolvers<void>();
    reading = read.promise;
    button('Remove')?.click(); await settle();
    assert(button('Remove')?.getAttribute('aria-busy') === 'true' && document.querySelector('dialog[open]') === null, 'What it asks depends on the server, so Remove waits for that');
    read.resolve();
    await until(() => button('Remove iPhone') !== undefined, 'Remove asks before it takes the phone away');
    button('Cancel')?.click();
    await until(() => button('Remove iPhone') === undefined, 'Cancel closes the question');
    assert(revokes === 0 && Number(value.phones.length) === 1, 'Cancel keeps the phone');
    button('Remove')?.click();
    await until(() => button('Remove iPhone') !== undefined, 'Remove asks again');
    const refusing = Promise.withResolvers<void>();
    before = refusing.promise; refused = 'iCloud is not reachable.';
    button('Remove iPhone')?.click(); await settle();
    button('Remove iPhone')?.click(); await settle();
    assert(Number(revokes) === 1 && button('Remove iPhone')?.getAttribute('aria-busy') === 'true' && button('Cancel')?.disabled === true, 'The pressed button waits, and takes no second press');
    refusing.resolve();
    await until(() => document.querySelector('dialog [role="alert"]')?.textContent === 'iCloud is not reachable.', 'A phone that was not removed says why in the question');
    assert(document.querySelectorAll('[role="alert"]').length === 1 && document.activeElement === button('Remove iPhone') && Number(value.phones.length) === 1, 'and only there, with the keyboard on its button');
    refused = null;
    button('Remove iPhone')?.click();
    await until(() => value.phones.length === 0 && button('Remove iPhone') === undefined, 'Remove iPhone takes the phone away');
    assert(Number(revokes) === 2, 'One press of it revokes once');
    publish({ availability: 'ready' }); await settle();

    // In its person's account it goes from there: it would go on with the other Macs, and with what it let in.
    const [studio, travel, lost, made] = ['16fd2706-8baf-433b-82eb-8c7fada847da', '0f8fad5b-d9cb-469f-a165-70867728950e', '7c9e6679-7425-40de-944b-e07fc1f90ae7', '7c9e6679-7425-40de-944b-e07fc1f90ae8'];
    const device = (deviceID: string, name: string, kind: RemoteDevice['kind'], letInBy: string[]): RemoteDevice =>
      ({ deviceID, name, kind, joinedAt: Date.now(), thisDevice: deviceID === studio, online: true, letInBy, counts: true });
    const dialog = () => document.querySelector<HTMLElement>('dialog[open]')?.innerText.replace(/\s+/g, ' ') ?? '';
    server = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Studio Mac', joining: null, state: 'connecting' };
    const paired = { pairedAt: null, reachedAt: null, linked: false, onServer: false };
    publish({ enabled: true, phones: [{ ...paired, grantID: 'other', phoneID: lost, name: 'Lost iPhone' }, { ...paired, grantID: 'mine', phoneID: 'mine', name: 'My iPhone' }] });
    await until(() => button('Remove') !== undefined, 'Another one is listed');
    const slow = Promise.withResolvers<void>();
    reading = slow.promise;
    button('Remove')?.click(); await settle();
    assert(Array.from(document.querySelectorAll('button')).filter(each => each.textContent === 'Remove' && !each.disabled).length === 1, 'While one is read about, no other question can come in its place');
    slow.resolve();
    const alone = 'Your other Macs keep it, as this one can’t tell them now. Remove it on them too.';
    await until(() => dialog().includes(alone), 'Without its account it says that the others keep it');
    const connected: RemoteServerStatus = { ...server, state: 'connected', account: { email: 'jane@example.com', admin: false, waiting: [], hasBook: true,
      devices: [device(studio, 'Studio Mac', 'mac', []), device(travel, 'Travel Mac', 'mac', [studio]), device(lost, 'iPhone', 'phone', [studio, travel]), device(made, 'iMac', 'mac', [lost])] } };
    server = connected;
    const asOpened = reads;
    await until(() => reads > asOpened + 1, 'The connection comes back meanwhile'); await settle();
    assert(dialog().includes('Remove Lost iPhone?') && dialog().includes(alone), `The question stays the one that was opened: ${dialog()}`);
    // Pressed by now, it can do more than it said, so it asks that first.
    button('Remove iPhone')?.click();
    await until(() => dialog().includes('Remove Lost iPhone?') && dialog().includes('It’s cut off at once, and can’t use this Mac any more. It let this device in. Tick what you don’t know, to remove it too. iMac'),
      'In the account it goes from every Mac, and asks about what it let in');
    assert(Number(revokes) === 2 && decided.length === 0 && document.activeElement === button('Cancel'), 'Nothing goes before that is answered');
    document.querySelector<HTMLInputElement>('dialog[open] input[type="checkbox"]')?.click();
    await settle();
    refused = 'The companion request is invalid.';
    button('Remove iPhone')?.click();
    await until(() => dialog().includes('The companion request is invalid.'), 'A phone that stayed says why');
    // Whoever has it can let in another before the next try, and the connection can go meanwhile.
    server.account?.devices.push(device(TAKEN, 'Mac Pro', 'mac', [lost]));
    await until(() => dialog().includes('Mac Pro'), 'What it let in since is asked about too');
    const there = server, readSoFar = reads;
    server = { host: there.host, email: there.email, name: there.name, joining: null, state: 'connecting' };
    await until(() => reads > readSoFar + 1, 'The server is read on'); await settle();
    const ticks = () => [...document.querySelectorAll<HTMLInputElement>('dialog[open] input[type="checkbox"]')];
    assert(ticks().map(tick => tick.checked).join() === 'true,false', `While it is away the question stays as it was: ${dialog()}`);
    ticks()[1].click(); await settle();
    server = there; refused = null; decided.length = 0;
    button('Remove iPhone')?.click();
    await until(() => decided.join() === `remove ${lost} ${made} ${TAKEN}` && dialog() === '', 'The account hears it');
    assert(Number(revokes) === 2, 'Its pairing ends by what the account says then');

    button('Check')?.click();
    await until(() => checks === 1, 'The connection is checked');
    assert(button('Check')?.getAttribute('aria-busy') === 'true' && button('Create code')?.disabled === true, 'It waits in its own button, and what stands beside it is off');
    failCheck?.(new Error('The helper on this Mac did not answer.'));
    await until(() => document.querySelector('[role="alert"] > span')?.textContent === 'Not checked. The helper on this Mac did not answer.', 'A check that failed says why on its row');
    button('Try again')?.click();
    await until(() => checks === 2 && button('Try again')?.getAttribute('aria-busy') === 'true', 'Another try is in flight');
    assert(toggle()?.disabled === false, 'An enabled Mac can still be disabled while checking');
    toggle()?.click();
    await until(() => !value.enabled && value.phones.length === 0, 'Disable removes local authority');
    finishCheck?.(value);

    const on = Promise.withResolvers<void>();
    before = on.promise;
    toggle()?.click(); await settle();
    const given = element<HTMLInputElement>('input[aria-label="Mac name"]');
    changeInput(given, 'Studio Mac');
    given.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    on.resolve();
    await until(() => value.enabled && value.macName === 'Studio Mac', 'A name given while access is being turned on follows it');
    await settle();
    assert(element<HTMLInputElement>('input[aria-label="Mac name"]').value === 'Studio Mac', 'and is not lost from the field');
    return [{ name: 'Explicit pairing approval' }, { name: 'Rename with access on' }, { name: 'Say why a name was not kept' }, { name: 'Say why a phone was not removed or iCloud not checked' }, { name: 'Two names at once' }, { name: 'Name a paired phone' },
      { name: 'Take a lost phone off the account' }, { name: 'Disable during a pending check' }, { name: 'Name the Mac while access turns on' }];
  }
  finally { dispose(); }
}
