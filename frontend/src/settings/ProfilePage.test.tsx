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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { ProfileView, signIns, type ProfileReads } from './ProfilePage';
import type { UserProfileDto } from '../types';

const NOW = Date.parse('2026-12-10T12:00:00Z');
const hosting = (login: string, provider: 'GITHUB' | 'GITLAB', connected = true) =>
  ({ account: { id: 1, instanceId: 1, remoteId: login, login }, instance: { id: 1, provider }, connected, permissions: null });
const provider = (id: string, label: string, readiness: string, workspaceId: string | null = null) => ({ id, label, readiness, workspaceId });

const READS = {
  hosting: [hosting('owner', 'GITHUB'), hosting('old-login', 'GITHUB', false), hosting('dev', 'GITLAB')],
  google: { accounts: [{ email: 'a@example.com', state: 'READY' }, { email: 'b@example.com', state: 'EXPIRED' }] },
  slack: { workspaces: [{ serverId: 's1', profile: { userId: 'U1', name: 'Alex', workspace: 'Example Team' } }, { serverId: 's2', profile: null }] },
  jira: [{ state: 'connected', sites: [{ id: '1', name: 'example', url: 'https://example.atlassian.net' }], account: { displayName: 'Alex' } }],
  providers: [
    provider('claude', 'Claude Code', 'READY'),
    provider('claude-account-1', 'Claude · Work', 'AUTHENTICATION_REQUIRED'),
    provider('codex', 'Codex', 'READY'),
    provider('antigravity', 'Antigravity', 'CLI_MISSING'),
    provider('antigravity-account-1', 'Antigravity · Spare', 'AUTHENTICATION_REQUIRED'),
    provider('api-key-1', 'DeepSeek · ds-001', 'READY'),
    provider('claude-account-2', 'Claude · Repo', 'READY', 'ws-1'),
  ],
  agents: [{ type: 'REVIEW', configId: 'claude-account-1' }],
  companion: { macName: 'Studio', phones: [{ grantID: 'g1', name: 'Alex’s iPhone', pairedAt: null, reachedAt: NOW - 2 * 60_000, linked: true, onServer: false }] },
} as unknown as ProfileReads;

const PROFILE = { login: 'owner', name: 'Alex Rivera', avatarUrl: 'https://avatars.example.com/u/1', htmlUrl: 'https://github.com/owner' } as UserProfileDto;

describe('profile', () => {
  it('lists each service Shifting is signed in to as you, with the problem it already reports', () => {
    const rows = signIns(READS);
    expect(rows.map(row => row.name)).toEqual(['GitHub', 'GitLab', 'Google Workspace', 'Slack', 'Jira', 'Claude', 'Codex']);
    expect(rows.map(row => row.accounts)).toEqual(['owner, old-login', 'dev', 'a@example.com, b@example.com', 'Example Team', 'example', 'Default, Work', 'Default']);
    expect(rows.map(row => row.problem)).toEqual(['Sign-in expired · old-login', null, 'Sign-in expired · b@example.com', null, null, 'Sign in needed · Work', null]);
    expect(rows.map(row => row.section)).toEqual(['github', 'gitlab', 'google', 'slack', 'jira', 'models', 'models']);
  });

  it('leaves out what is not set up: no GitHub, no Google, a CLI that is missing, keys and repository accounts', () => {
    const rows = signIns({ hosting: [], google: { accounts: [] }, slack: null, jira: [], providers: READS.providers, agents: [], companion: null } as unknown as ProfileReads);
    expect(rows.map(row => row.name)).toEqual(['Claude', 'Codex']);
    expect(rows[0].accounts).toBe('Default');
  });

  it('counts a signed-out agent only while some work is set to use it, and draws one without a mark as a bot', () => {
    const spare = [provider('antigravity-account-1', 'Antigravity · Spare', 'AUTHENTICATION_REQUIRED')];
    const reads = (agents: { type: string; configId: string }[]) => ({ hosting: [], google: null, slack: null, jira: [], providers: spare, agents, companion: null }) as unknown as ProfileReads;
    expect(signIns(reads([]))).toEqual([]);
    const [row] = signIns(reads([{ type: 'DEVELOPMENT', configId: 'antigravity-account-1' }]));
    expect([row.name, row.accounts, row.problem]).toEqual(['Antigravity', 'Spare', 'Sign in needed · Spare']);
    expect(renderToStaticMarkup(<>{row.icon}</>)).toContain('lucide-bot');
  });

  it('shows who you are, links each row to its settings page and lists this Mac and its iPhones', () => {
    const page = renderToStaticMarkup(<ProfileView profile={PROFILE} reads={READS} now={NOW} />);
    expect(page).toContain('Alex Rivera');
    expect(page).toContain('@owner on GitHub · your account lives on this Mac');
    expect(page).toContain('Edit on GitHub');
    expect(page).toContain('href="#/settings/integrations/github"');
    expect(page).toContain('href="#/settings/agents/models"');
    expect(page).toContain('<span class="profile-warn">Sign-in expired · b@example.com</span>');
    expect(page).toContain('Studio');
    expect(page).toContain('Paired · seen 2 minutes ago');
    expect(page).toContain('href="#/settings/app/iphone"');
  });

  it('still reads well before anything loads and without a GitHub sign-in', () => {
    const page = renderToStaticMarkup(<ProfileView profile={null} reads={null} now={NOW} />);
    expect(page).toContain('Your account lives on this Mac');
    expect(page).toContain('Reading your sign-ins…');
    expect(page).not.toContain('Edit on GitHub');
    const empty = renderToStaticMarkup(<ProfileView profile={null} reads={{ hosting: [], google: null, slack: null, jira: [], providers: [], agents: [], companion: null }} now={NOW} />);
    expect(empty).toContain('Nothing is signed in yet.');
  });
});
