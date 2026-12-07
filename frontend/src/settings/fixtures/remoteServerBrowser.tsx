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

import type { RemoteServerJoin, RemoteServerStatus } from '@shifting/remote/contracts';
import { createRoot, type Root } from 'react-dom/client';
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import RemoteServerPage from '../RemoteServerPage';
import '../../index.css';
import '../../css/settings-window.css';

let root: Root | null = null;
let status: RemoteServerStatus | null;
let calls: string[];
const JANE = '0f8fad5b-d9cb-469f-a165-70867728950e';
const SAM = '7c9e6679-7425-40de-944b-e07fc1f90ae7';
const STUDIO = '16fd2706-8baf-433b-82eb-8c7fada847da';
const member = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Jane’s MacBook Pro', setup: false } as const;

/** The settings window's page column at the narrowest window: 1000 wide less the 320 px sidebar. */
async function mount(initial: RemoteServerStatus | null, joined: (join: RemoteServerJoin) => RemoteServerStatus | null = () => null) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="width:680px;height:100vh;overflow:auto;padding:34px 44px;box-sizing:border-box"></div>';
  status = initial === null ? null : structuredClone(initial);
  calls = [];
  const answer = async () => structuredClone(status);
  const bridge: Partial<Bridge> = {
    readCompanion: async () => ({ macName: 'Jane’s MacBook Pro' }) as Awaited<ReturnType<Bridge['readCompanion']>>,
    openExternal: async url => { calls.push(`open ${url}`); },
    getRemoteServer: answer,
    setRemoteServer: async join => { calls.push(join === null ? 'leave' : `join ${JSON.stringify(join)}`); status = join === null ? null : joined(join); return answer(); },
    retryRemoteServer: async () => { calls.push('retry'); return answer(); },
    decideRemoteServer: async (macID, choice) => { calls.push(`${choice} ${macID}`); return answer(); },
  };
  window.bridge = bridge as Bridge;
  root = createRoot(element('#root'));
  root.render(<RemoteServerPage />);
  await until(() => document.querySelector('.setw-card') !== null, `The page reads the helper: ${text()}`);
}

const text = () => document.body.textContent?.replace(/\s+/g, ' ') ?? '';

function fill(address: string, email: string) {
  changeInput(element<HTMLInputElement>('#remote-address'), address);
  changeInput(element<HTMLInputElement>('#remote-email'), email);
}

export async function run() {
  const scenarios: Record<string, () => Promise<void>> = {
    async 'asks to join after showing what moves, then waits with its code'() {
      await mount(null, join => ({ ...member, ...join, state: 'waiting', requestCode: '482913', expiresAt: Date.now() + 86_400_000 }));
      fill('shifting example', 'jane@example.com');
      button('Continue').click(); await settle();
      assert(text().includes('Enter the address your admin gave you') && element('#remote-address').getAttribute('aria-invalid') === 'true',
        'An address it can’t read says so beside the field');
      fill(' shifting.example.com ', 'jane');
      button('Continue').click(); await settle();
      assert(text().includes('Enter your email') && calls.length === 0, 'A wrong email says so too, and nothing is sent');
      fill('shifting.example.com', 'jane@example.com');
      button('Continue').click(); await settle();
      assert(text().includes('Jane’s MacBook Pro asks to join as jane@example.com. The admin decides.') && text().includes('What the server can see')
        && !text().includes('Who gets in') && calls.length === 0, 'Continue shows what moves before anything is sent');
      button('Ask to join').click();
      await until(() => text().includes('482 913'), 'The request waits with its code');
      assert(calls.join() === `join ${JSON.stringify({ host: 'shifting.example.com', email: 'jane@example.com', name: 'Jane’s MacBook Pro' })}`, 'It asks once, as this Mac');
      status = { ...member, state: 'connected', admin: false };
      await until(() => text().includes('Connected') && !text().includes('482 913'), 'The page moves on by itself once the admin approves');
    },
    async 'sets up the admin’s Mac from the setup line'() {
      await mount(null, join => ({ ...member, ...join, setup: true, state: 'connecting' }));
      fill('10.0.4.20 · 7F3A-91C2/ABCD-EFGH-JKMN-PQRS', 'admin@example.com');
      button('Continue').click(); await settle();
      assert(text().includes('From the setup line. Jane’s MacBook Pro becomes the admin, admin@example.com.') && text().includes('Who gets in'),
        'The setup line makes this Mac the admin');
      button('Set up').click();
      await until(() => text().includes('Connecting…'), 'It connects to set up');
      assert(calls.join() === `join ${JSON.stringify({ host: '10.0.4.20', fingerprint: '7F3A-91C2', setupCode: 'ABCD-EFGH-JKMN-PQRS', email: 'admin@example.com',
        name: 'Jane’s MacBook Pro' })}`, 'The fingerprint and setup code go with it');
    },
    async 'answers requests and asks before removing a member or the server'() {
      await mount({ host: '10.0.4.20', fingerprint: '7F3A-91C2', email: 'admin@example.com', name: 'Studio Mac', setup: false, state: 'connected', admin: true, roster: {
        requests: [{ macID: JANE, name: 'Jane’s MacBook Pro', email: 'jane@example.com', code: '482913', askedAt: Date.now() - 120_000, expiresAt: Date.now() + 86_000_000 }],
        members: [{ macID: STUDIO, name: 'Studio Mac', email: 'admin@example.com', joinedAt: Date.now() - 86_400_000, admin: true },
          { macID: SAM, name: 'Sam’s Mac mini', email: 'sam@example.com', joinedAt: Date.now() - 3_600_000, admin: false }],
      } });
      button('Approve').click(); await settle();
      await until(() => calls.includes(`approve ${JANE}`) && !button('Approve').disabled, 'Approve answers that request');
      const sam = [...document.querySelectorAll<HTMLElement>('.setw-row')].find(row => row.textContent?.includes('Sam’s Mac mini'));
      assert(sam !== undefined, 'Sam’s Mac is a member');
      button('Remove', sam).click(); await settle();
      assert(text().includes('Remove Sam’s Mac mini?') && text().includes('To come back, sam@example.com asks again and you approve.') && calls.length === 1,
        'Removing a member asks first');
      button('Remove Mac').click();
      await until(() => calls.includes(`remove ${SAM}`), 'Confirming removes it');
      await until(() => document.querySelector('dialog[open]') === null, 'The question closes');
      button('Remove').click(); await settle();
      assert(text().includes('Remove 10.0.4.20 · 7F3A-91C2?') && text().includes('set it up with a new setup line'), 'Removing the server asks first');
      button('Remove server').click();
      await until(() => calls.includes('leave') && document.querySelector('#remote-address') !== null, 'Confirming leaves and forgets it');
    },
    async 'counts down to the next try, and tries now'() {
      await mount({ ...member, state: 'connecting', nextTryAt: Date.now() + 5_500 });
      assert(/trying again in [56] s/.test(text()) && text().includes('Your iPhones still reach this Mac through iCloud meanwhile.'), 'It shows when it tries next');
      button('Try now').click();
      await until(() => calls.includes('retry'), 'Try now asks the helper to connect now');
      status = { ...member, state: 'connecting' };
      await until(() => text().includes('Can’t reach it · trying now'), 'A try in progress after a failure says so');
    },
    async 'opens iPhone access while paused and fits real-length names'() {
      await mount({ ...member, host: 'shifting.engineering-infrastructure.example-company.com', state: 'paused' });
      button('Open iPhone access').click(); await settle();
      assert(window.location.hash === '#/settings/personal/iphone', 'Open iPhone access goes to its settings');
      await mount({ ...member, email: 'jane.alexandra.montgomery-smithson@engineering.example-company.com', state: 'connected', admin: true, roster: {
        requests: [{ macID: JANE, name: 'Jane Alexandra Montgomery-Smithson’s MacBook Pro (16-inch, 2026)', email: 'jane.alexandra.montgomery-smithson@engineering.example-company.com',
          code: '482913', askedAt: Date.now(), expiresAt: Date.now() + 86_000_000 }],
        members: [{ macID: STUDIO, name: 'Studio Mac', email: 'admin@example.com', joinedAt: Date.now(), admin: true }],
      } });
      const page = element('#root');
      assert(page.scrollWidth <= page.clientWidth && [...document.querySelectorAll('.setw-card')].every(card => card.scrollWidth <= card.clientWidth),
        'Nothing is wider than the page at the narrowest window');
    },
  };
  const results = await runScenarios(Object.entries(scenarios));
  root?.unmount();
  return results;
}
