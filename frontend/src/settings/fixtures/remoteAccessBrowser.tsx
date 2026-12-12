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
import type { CompanionBridge, CompanionView } from '../../companion/contracts';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, changeInput, element, settle, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import RemoteAccessPage from '../RemoteAccessPage';
import '../../index.css';
import '../../css/settings-window.css';

export async function run(): Promise<{ name: string }[]> {
  let value: CompanionView = { enabled: false, availability: 'disabled', macName: null, invitation: null, pendingPhone: null,
    phones: [], localNetworkDenied: false, lastSyncedAt: null, contentBytes: null, message: null };
  let receive: ((next: CompanionView) => void) | undefined;
  let approvals = 0;
  let revokes = 0;
  const renames: string[] = [];
  let finishCheck: ((next: CompanionView) => void) | undefined;
  const publish = (change: Partial<CompanionView>) => { value = { ...value, ...change }; receive?.(value); return value; };
  const bridge: CompanionBridge = {
    readCompanion: async () => value,
    checkCompanion: () => new Promise(resolve => { finishCheck = resolve; }),
    enableCompanion: async name => publish({ enabled: true, macName: name, availability: 'ready' }),
    renameCompanion: async name => { renames.push(name); return publish({ macName: name }); },
    disableCompanion: async () => publish({ enabled: false, phones: [], invitation: null, pendingPhone: null }),
    createCompanionInvitation: async () => publish({ invitation: { invitationID: 'invitation', issuedAt: Date.now(), expiresAt: Date.now() + 300_000, code: '123456' } }),
    approveCompanion: async (invitationID, claimID) => {
      assert(invitationID === 'invitation' && claimID === 'claim', 'Approve keeps the displayed invitation and claim');
      approvals++;
      return publish({ phones: [{ grantID: 'grant', name: 'My iPhone', pairedAt: Date.now(), reachedAt: null, linked: false, onServer: false }], pendingPhone: null, invitation: null });
    },
    revokeCompanion: async () => {
      revokes++;
      return publish({ phones: [] });
    },
    renameCompanionPhone: async (grantID, name) => publish({ phones: value.phones.map(phone => phone.grantID === grantID ? { ...phone, name } : phone) }),
    openLocalNetworkPrivacy: async () => {},
    onCompanionChanged: callback => { receive = callback; return () => { receive = undefined; }; },
  };
  window.bridge = bridge as Bridge;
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
    await until(() => button('Approve iPhone') !== undefined, 'The candidate needs explicit approval');
    const details = document.querySelector('details');
    assert(details !== null && !details.open, 'Connection details are collapsed during normal approval');
    details.querySelector('summary')?.click();
    assert(details.open && details.textContent?.includes('1234 abcd'), 'The fingerprint is available in optional connection details');
    button('Approve iPhone')?.click();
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

    const phoneName = () => element<HTMLInputElement>('input[aria-label="iPhone name"]');
    changeInput(phoneName(), '  Work iPhone ');
    phoneName().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    await until(() => value.phones[0]?.name === 'Work iPhone' && phoneName().value === 'Work iPhone' && !phoneName().disabled, 'The phone takes the name given here');
    changeInput(phoneName(), ' ');
    phoneName().dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
    await settle();
    assert(phoneName().value === 'Work iPhone' && value.phones[0]?.name === 'Work iPhone', 'An emptied phone name goes back to the saved one');

    button('Remove')?.click();
    await until(() => button('Remove iPhone') !== undefined, 'Remove asks before it takes the phone away');
    button('Cancel')?.click();
    await until(() => button('Remove iPhone') === undefined, 'Cancel closes the question');
    assert(revokes === 0 && Number(value.phones.length) === 1, 'Cancel keeps the phone');
    button('Remove')?.click();
    await until(() => button('Remove iPhone') !== undefined, 'Remove asks again');
    button('Remove iPhone')?.click();
    await until(() => value.phones.length === 0 && button('Remove iPhone') === undefined, 'Remove iPhone takes the phone away');
    assert(Number(revokes) === 1, 'One confirmed Remove revokes once');

    button('Check connection')?.click();
    await until(() => finishCheck !== undefined, 'Connection check is in flight');
    assert(toggle()?.disabled === false, 'An enabled Mac can still be disabled while checking');
    toggle()?.click();
    await until(() => !value.enabled && value.phones.length === 0, 'Disable removes local authority');
    finishCheck?.(value);
    return [{ name: 'Explicit pairing approval' }, { name: 'Rename with access on' }, { name: 'Name a paired phone' }, { name: 'Disable during a pending check' }];
  }
  finally { dispose(); }
}
