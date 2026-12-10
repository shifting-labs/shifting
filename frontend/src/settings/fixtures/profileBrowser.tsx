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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, element, until } from '../../fixtures/harness';
import type { ScenarioResult } from '../../fixtures/browserFixture';
import type { Bridge } from '../../types';
import ProfilePage from '../ProfilePage';
import '../../index.css';
import '../../css/settings-window.css';

const opened: string[] = [];

function bridge(signedIn: boolean): Bridge {
  const github = (login: string, connected: boolean) => ({ account: { id: 1, instanceId: 1, remoteId: login, login }, instance: { id: 1, provider: 'GITHUB' }, connected, permissions: null });
  const provider = (id: string, label: string, readiness: string) => ({ id, label, readiness, workspaceId: null });
  return {
    getUserProfile: async () => {
      if (!signedIn) throw new Error('No GitHub sign-in');
      return { login: 'owner', name: 'Alex Rivera', avatarUrl: '', htmlUrl: 'https://github.com/owner' };
    },
    listHostingAccounts: async () => signedIn ? [github('owner', true)] : [],
    getGoogleStatus: async () => ({ connector: null, signIn: null,
      accounts: signedIn ? [{ email: 'alex@example.com', state: 'READY' }, { email: 'alex.rivera@example.org', state: 'EXPIRED' }] : [] }),
    getSlack: async () => ({ workspaces: signedIn ? [{ serverId: 's', profile: { userId: 'U', name: 'Alex', workspace: 'Example Team' } }] : [] }),
    listJiraConnections: async () => signedIn ? [{ state: 'connected', sites: [{ id: '1', name: 'example', url: 'https://example.atlassian.net' }], account: null }] : [],
    getModelSettings: async () => ({ agents: [], apiKeys: [], keyProviders: [],
      providers: signedIn ? [provider('claude', 'Claude', 'READY'), provider('codex', 'Codex', 'READY')] : [] }),
    readCompanion: async () => ({ macName: 'Studio', phones: signedIn
      ? [{ grantID: 'g', name: 'Alex’s iPhone', pairedAt: null, reachedAt: Date.now() - 120_000, linked: true, onServer: false }] : [] }),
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

/** Renders the page at a width, waits for its reads, and checks nothing runs past the page sideways. */
async function show(signedIn: boolean, width: number, rows: number) {
  window.bridge = bridge(signedIn);
  const fixture = createFixtureRoot();
  fixture.host.className = 'setw-scroll';
  fixture.host.style.cssText = `width: ${width}px; height: 760px`;
  flushSync(() => fixture.root.render(<ProfilePage />));
  await until(() => !(fixture.host.textContent ?? '').includes('Reading your sign-ins'), 'The sign-ins never loaded');
  await until(() => fixture.host.querySelectorAll('.profile-link').length === rows, `Expected ${rows} rows`);
  assert(fixture.host.scrollWidth === fixture.host.clientWidth, `The page overflows sideways at ${width}px`);
  for (const row of fixture.host.querySelectorAll<HTMLElement>('.profile-link')) {
    assert(row.getBoundingClientRect().right <= fixture.host.getBoundingClientRect().right, 'A row runs past the page');
  }
  return fixture;
}

export async function run(): Promise<ScenarioResult[]> {
  return [
    await scenario('lists every sign-in, marks the one that needs you, and opens GitHub to edit the profile', async () => {
      const fixture = await show(true, 900, 8);
      const page = fixture.host;
      // The profile is read once the sign-ins show a GitHub account, so it lands after the rows.
      await until(() => element('.profile-me__name', page).textContent === 'Alex Rivera', 'The name comes from GitHub');
      const warn = element('.profile-warn', page);
      assert(warn.textContent === 'Sign-in expired · alex.rivera@example.org', 'The expired Google account is named');
      assert(warn.closest('a')?.getAttribute('href') === '#/settings/integrations/google', 'Its row opens Google Workspace settings');
      assert(page.textContent?.includes('Paired · seen 2 minutes ago') === true, 'The iPhone says when it was last seen');
      element<HTMLButtonElement>('.profile-me button', page).click();
      await until(() => opened.length === 1, 'Edit on GitHub opened nothing');
      assert(opened[0] === 'https://github.com/settings/profile', 'Edit on GitHub opens the profile settings');
      fixture.dispose();
    }),
    await scenario('keeps a narrow window tidy', async () => {
      (await show(true, 380, 8)).dispose();
    }),
    await scenario('reads well with nothing signed in and no GitHub profile', async () => {
      const fixture = await show(false, 900, 1);
      assert(element('.profile-me__name', fixture.host).textContent === 'You', 'Without GitHub the page says You');
      assert(fixture.host.textContent?.includes('Nothing is signed in yet.') === true, 'An empty list says how to start');
      assert(fixture.host.querySelector('.profile-me button') === null, 'No GitHub, no Edit on GitHub');
      fixture.dispose();
    }),
  ];
}
