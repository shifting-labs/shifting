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
import { createRoot, type Root } from 'react-dom/client';
import { GOOGLE_CHANGED, type GoogleAccount, type GoogleStatus } from '@shifting/google/contracts';
import { GoogleSettings } from '../google';
import type { Bridge } from '../../types';
import { assert, settle, runScenarios } from '../../fixtures/harness';
import '../../css/base.css';
import '../../css/settings-window.css';

let root: Root | null = null;
let status: GoogleStatus;
let calls: string[];
const ONE = '00000000-0000-0000-0000-000000000001';
const TWO = '00000000-0000-0000-0000-000000000002';
const account = (profile: string, email: string, state: GoogleAccount['state'] = 'READY', problem: string | null = null): GoogleAccount =>
  ({ profile, accountId: `people/${profile.slice(-1)}`, email, name: 'Jamie Lee', state, problem });
const ready = (accounts: GoogleAccount[] = []): GoogleStatus => ({ connector: { state: 'READY', step: 0, failure: null }, accounts, signIn: null });

async function mount(initial: GoogleStatus) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="height:100vh;overflow:auto;padding:40px 32px"></div>';
  status = structuredClone(initial);
  calls = [];
  const answer = () => structuredClone(status);
  const bridge: Partial<Bridge> = {
    getGoogleStatus: async () => answer(),
    installGoogleConnector: async () => { calls.push('install'); status.connector = { state: 'INSTALLING', step: 1, failure: null }; return answer(); },
    addGoogleAccount: async () => { calls.push('add'); status.signIn = { profile: null, state: 'WAITING', message: null }; return answer(); },
    reconnectGoogleAccount: async profile => { calls.push(`reconnect ${profile}`); status.signIn = { profile, state: 'WAITING', message: null }; return answer(); },
    removeGoogleAccount: async profile => { calls.push(`remove ${profile}`); status.accounts = status.accounts.filter(item => item.profile !== profile); return answer(); },
    cancelGoogleSignIn: async () => { calls.push('cancel'); status.signIn = null; return answer(); },
    dismissGoogleSignIn: async () => { calls.push('dismiss'); status.signIn = null; return answer(); },
  };
  window.bridge = bridge as Bridge;
  const host = document.getElementById('root');
  assert(host !== null, 'Fixture root exists');
  root = createRoot(host);
  root.render(<GoogleSettings />);
  await settle(); await settle();
}

async function changed(next: (current: GoogleStatus) => void) {
  next(status);
  window.dispatchEvent(new Event(GOOGLE_CHANGED));
  await settle(); await settle();
}

function button(label: string, scope: ParentNode = document): HTMLButtonElement {
  const value = [...scope.querySelectorAll('button')].find(item => item.textContent?.trim() === label || item.getAttribute('aria-label') === label);
  assert(value !== undefined, `Missing button ${label}`);
  return value;
}

const text = () => document.body.textContent ?? '';

export async function run() {
  const scenarios: Record<string, () => Promise<void>> = {
    async 'installs the connector step by step and keeps a failed reason folded'() {
      await mount({ connector: { state: 'MISSING', step: 0, failure: null }, accounts: [], signIn: null });
      assert(text().includes('Needed for Gmail and Calendar here, and for agents'), 'A missing connector says what it is for');
      assert(button('Add account').disabled, 'No account can be added before the connector');
      button('Install').click(); await settle(); await settle();
      await changed(current => { current.connector = { state: 'INSTALLING', step: 2, failure: null }; });
      assert(text().includes('Installing packages · 2 of 3'), 'Installing shows its step');
      assert(document.querySelector('[role="progressbar"]')?.getAttribute('aria-valuenow') === '2', 'The bar follows the step');
      const output = ['Connector setup failed. Check Node.js, npm and your network, then retry.', 'npm error code EACCES', 'npm error syscall mkdir',
        'npm error path ~/.gemini/extensions/google-workspace/node_modules/@modelcontextprotocol/sdk/dist/esm/server/streamableHttp', 'npm error errno -13',
        'npm error Your cache folder contains root-owned files.'].join('\n');
      await changed(current => { current.connector = { state: 'FAILED', step: 0, failure: output }; });
      assert(text().includes('Install failed') && button('Retry') !== null, 'A failed install offers Retry');
      const pre = document.querySelector('.gw-failure pre');
      assert(pre?.classList.contains('is-folded'), 'A long reason starts folded');
      button('Show all 6 lines').click(); await settle();
      assert(!pre?.classList.contains('is-folded'), 'Show all opens it in place');
      assert(document.querySelector('[role="alert"]') === null, 'A failed background install is no banner');
    },
    async 'adds an account through the browser and cancels the wait'() {
      await mount(ready());
      assert(text().includes('No account. Add one to see Gmail and Calendar here.'), 'No account says what to do first');
      button('Add account').click(); await settle(); await settle();
      assert(calls.includes('add') && text().includes('Waiting for Google in your browser'), 'Add account waits on the browser');
      assert(button('Add account').disabled, 'A second sign-in cannot start');
      button('Cancel').click(); await settle(); await settle();
      assert(calls.includes('cancel') && !text().includes('Waiting for Google'), 'Cancel ends the wait');
    },
    async "shows Google's refusal plainly with no retry"() {
      const refusal = "Access blocked: jamie@work.example.com's administrator has not allowed this app. Error 400: admin_policy_enforced";
      await mount({ ...ready([account(ONE, 'jamie@example.com')]), signIn: { profile: null, state: 'REFUSED', message: refusal } });
      assert(text().includes('Google refused the sign-in') && text().includes(refusal), "Google's words are shown as they came");
      assert(text().includes('Only your Google Workspace admin can allow it.'), 'An admin block says who can lift it');
      assert(![...document.querySelectorAll('button')].some(item => item.textContent?.trim() === 'Retry'), 'A refusal is not retried');
      button('Dismiss').click(); await settle(); await settle();
      assert(calls.includes('dismiss') && !text().includes('Google refused'), 'Dismiss clears it');
    },
    async 'marks an expired sign-in and reconnects only that account'() {
      await mount(ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org', 'EXPIRED', 'invalid_grant')]));
      const rows = [...document.querySelectorAll<HTMLElement>('.gw-account')];
      assert(rows.length === 2 && rows[1].textContent?.includes('Expired'), 'The expired account is marked');
      assert(!rows[0].textContent?.includes('Expired'), 'Only that account is marked');
      assert(document.querySelectorAll('img').length === 0, 'No letter or stand-in picture is drawn for a person');
      button('Reconnect', rows[1]).click(); await settle(); await settle();
      assert(calls.includes(`reconnect ${TWO}`), 'Reconnect names its account');
      const waiting = document.querySelectorAll<HTMLElement>('.gw-account')[1];
      assert(waiting.textContent?.includes('Waiting for Google in your browser'), 'The account row waits on the browser');
    },
    async 'confirms before removing an account and removes only that one'() {
      await mount(ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org')]));
      button('Remove', document.querySelectorAll<HTMLElement>('.gw-account')[1]).click(); await settle();
      assert(text().includes('Remove jamie.lee@example.org?') && text().includes('This clears its sign-in on this Mac.'), 'Remove asks first');
      assert(calls.length === 0, 'Opening the question removes nothing');
      button('Yes, remove account').click(); await settle(); await settle();
      assert(calls.includes(`remove ${TWO}`) && document.querySelectorAll('.gw-account').length === 1, 'Only that account goes');
    },
  };
  const results = await runScenarios(Object.entries(scenarios));
  root?.unmount();
  return results;
}
