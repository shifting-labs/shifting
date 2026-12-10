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
import { createFixtureRoot } from './reactFixture';
import { assert, element, settle, until } from './harness';
import type { ScenarioResult } from './browserFixture';
import type { Bridge } from '../types';
import { RailTools } from '../RailPlaces';
import '../index.css';

const now = Date.now();
const at = (hours: number) => new Date(now + hours * 3_600_000).toISOString();
const opened: string[] = [];
const visits: string[] = [];
let usageReads = 0;
// Read afresh each time: an assert on window.location.hash would narrow it for the checks after.
const hash = (): string => window.location.hash;

export function install(): void {
  window.bridge = {
    getUserProfile: async () => ({ login: 'owner', name: 'Alex Rivera', avatarUrl: '', htmlUrl: 'https://github.com/owner' }),
    listHostingAccounts: async () => [{ account: { id: 1, instanceId: 1, remoteId: 'owner', login: 'owner' }, instance: { id: 1, provider: 'GITHUB' }, connected: true, permissions: null }],
    getGoogleStatus: async () => ({ connector: null, signIn: null, accounts: [{ email: 'alex@example.com', state: 'EXPIRED' }] }),
    listJiraConnections: async () => [],
    getModelSettings: async () => ({ agents: [], apiKeys: [], keyProviders: [], providers: [{ id: 'claude', label: 'Claude', readiness: 'READY', workspaceId: null }] }),
    getUsageAccounts: async () => [{ id: 'claude', label: 'Claude' }, { id: 'codex', label: 'Codex' }, { id: 'api-key-1', label: 'DeepSeek · ds-001' }],
    getProviderUsage: async (accountId: string) => {
      usageReads++;
      const limit = (id: string, label: string, usedPercent: number, since: number, until: number) =>
        ({ id, label, usedPercent, startsAt: at(-since), resetsAt: at(until), amount: null, readings: [] });
      return { accountId, plan: null, checkedAt: new Date().toISOString(), message: null, balances: [],
        windows: accountId === 'claude' ? [limit('five_hour', '5-hour', 62, 2, 3), limit('weekly', 'Weekly', 20, 50, 100)] : [limit('weekly', 'Weekly', 31, 70, 100)] };
    },
    getAppVersion: async () => ({ version: '0.6.0' }),
    openInAppBrowser: async (url: string) => { opened.push(url); },
  } as unknown as Bridge;
}

async function scenario(name: string, body: () => Promise<void>): Promise<ScenarioResult> {
  try {
    await body();
    return { name };
  } catch (error) {
    return { name, error: error instanceof Error ? error.message : String(error) };
  }
}

/** The column's foot, as the left column draws it, at the bottom of the window. */
export async function mount(): Promise<HTMLElement> {
  install();
  const fixture = createFixtureRoot();
  fixture.host.className = 'browser-rail';
  fixture.host.style.cssText = 'position: fixed; inset: auto auto 0 0; width: 40px; height: auto; padding: 4px';
  flushSync(() => fixture.root.render(<RailTools current="home" onNavigate={page => visits.push(page)} githubConnected />));
  await until(() => element('.account-button').getAttribute('aria-label') === 'Alex Rivera, account, needs you', 'The photo never learned your name or the problem');
  return fixture.host;
}

export async function openMenu(): Promise<HTMLElement> {
  element<HTMLButtonElement>('.account-button').click();
  await until(() => document.querySelector('.account-menu:popover-open .account-menu__limit') !== null, 'The menu never showed plan limits');
  return element<HTMLElement>('.account-menu:popover-open');
}

export async function run(): Promise<ScenarioResult[]> {
  await mount();
  return [
    await scenario('marks your photo when a sign-in needs you, and names it at the top of the menu', async () => {
      assert(document.querySelector('.account-dot') !== null, 'The photo needs a dot');
      const menu = await openMenu();
      const alert = element('.account-menu__alert', menu);
      assert(alert.textContent?.includes('Sign-in expired · alex@example.com') === true, 'The menu says which sign-in expired');
      element<HTMLButtonElement>('.account-menu__fix', alert).click();
      await settle();
      assert(hash() === '#/settings/integrations/google', 'Reconnect opens its settings page');
      assert(document.querySelector('.account-menu:popover-open') === null, 'Following a row closes the menu');
    }),
    await scenario('shows each plan account’s tightest limit and opens Usage', async () => {
      const before = usageReads;
      const menu = await openMenu();
      const limits = [...menu.querySelectorAll('.account-menu__limit')].map(limit => limit.textContent ?? '');
      assert(limits.length === 2, 'One limit per plan account, none for API keys');
      assert(limits[0].includes('Claude') && limits[0].includes('5-hour') && limits[0].includes('62%') && limits[0].includes('Out in'), 'Claude’s 5-hour limit runs out first');
      assert(limits[1].includes('Codex') && limits[1].includes('31%') && !limits[1].includes('Out in'), 'Codex is on pace');
      assert(usageReads - before === 2, 'Each open reads the plan accounts, and only them');
      assert(menu.textContent?.includes('Shifting 0.6.0') === true, 'The version shows at the foot');
      const rect = menu.getBoundingClientRect();
      assert(rect.left >= 40 && rect.right <= innerWidth && rect.top >= 0 && rect.bottom <= innerHeight, 'The menu stays in the window, beside the column');
      element<HTMLButtonElement>('.account-menu__usage', menu).click();
      await settle();
      assert(hash() === '#/settings/account/usage', 'The limits open Usage');
    }),
    await scenario('opens Profile, Resources, Settings and the guide', async () => {
      const follow = async (selector: (menu: HTMLElement) => HTMLButtonElement) => { selector(await openMenu()).click(); await settle(); };
      const item = (label: string) => (menu: HTMLElement) => [...menu.querySelectorAll<HTMLButtonElement>('.account-menu__item')]
        .find(button => button.textContent?.startsWith(label)) ?? (() => { throw new Error(`Missing ${label}`); })();
      await follow(menu => element<HTMLButtonElement>('.account-menu__me', menu));
      assert(hash() === '#/settings/account/profile', 'Your name opens Profile');
      await follow(item('Resources'));
      assert(hash() === '#/settings/account/resources', 'Resources opens in the account window');
      await follow(item('Settings'));
      assert(visits.at(-1) === 'settings', 'Settings opens where you left it');
      await follow(item('Guide'));
      await until(() => opened.length === 1, 'The guide never opened');
      assert(opened[0].endsWith('/documentation.html'), 'Guide opens the website guide');
    }),
  ];
}
