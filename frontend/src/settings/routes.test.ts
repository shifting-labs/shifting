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
import { describe, expect, it, vi } from 'vitest';
import {
  SETTINGS_ENTRIES,
  entryFor,
  matchesSearch,
  settingsLocationFromRoute,
  settingsRoute,
} from './routes';

describe('settings routes', () => {
  it('round-trips every page', () => {
    for (const entry of SETTINGS_ENTRIES) {
      const workspaceId = entry.group === 'Workspace' ? 'ws-1' : null;
      const parsed = settingsLocationFromRoute(settingsRoute(entry.section, workspaceId));
      expect(parsed).toEqual({ section: entry.section, workspaceId });
    }
  });

  it('opens Profile first, under Account, and finds it by the services it lists', () => {
    expect(settingsRoute('profile')).toBe('#/settings/account/profile');
    expect(SETTINGS_ENTRIES[0].section).toBe('profile');
    expect(matchesSearch(entryFor('profile'), 'slack')).toBe(true);
  });

  it('opens Usage under Account, after Profile, and finds it by what it shows', () => {
    expect(settingsRoute('usage')).toBe('#/settings/account/usage');
    expect(SETTINGS_ENTRIES[1].section).toBe('usage');
    expect(matchesSearch(entryFor('usage'), 'tokens')).toBe(true);
  });

  it('opens Resources under Account, after Usage, and finds it by its tiles', () => {
    expect(settingsRoute('resources')).toBe('#/settings/account/resources');
    expect(SETTINGS_ENTRIES[2].section).toBe('resources');
    expect(matchesSearch(entryFor('resources'), 'disk')).toBe(true);
  });

  it('exposes browser behavior under App and finds it by its setting name', () => {
    expect(settingsRoute('browser')).toBe('#/settings/app/browser');
    expect(entryFor('browser').group).toBe('App');
    expect(matchesSearch(entryFor('browser'), 'full screen behavior')).toBe(true);
  });

  it('finds the keyboard reference under App by shortcut or navigation', () => {
    expect(settingsRoute('shortcuts')).toBe('#/settings/app/shortcuts');
    expect(entryFor('shortcuts').group).toBe('App');
    expect(matchesSearch(entryFor('shortcuts'), 'shortcut')).toBe(true);
    expect(matchesSearch(entryFor('shortcuts'), 'navigation')).toBe(true);
  });

  it('keeps Today and Assistant together on one Agents page, and the built-in rules on Rules', () => {
    expect(settingsRoute('features')).toBe('#/settings/agents/features');
    for (const row of ['working days', 'enable assistant', 'assistant can start tasks', 'dictation', 'spoken language', 'written language']) {
      expect(SETTINGS_ENTRIES.filter(entry => matchesSearch(entry, row)).map(entry => entry.section)).toEqual(['features']);
    }
    // Today's picks is a built-in rule, so "today" finds both pages.
    expect(SETTINGS_ENTRIES.filter(entry => matchesSearch(entry, 'today')).map(entry => entry.section)).toEqual(['features', 'rules']);
    expect(SETTINGS_ENTRIES.filter(entry => matchesSearch(entry, 'decide for me')).map(entry => entry.section)).toEqual(['rules']);
  });

  it('places Jira accounts under Integrations', () => {
    expect(settingsRoute('jira')).toBe('#/settings/integrations/jira');
    expect(matchesSearch(entryFor('jira'), 'reconnect')).toBe(true);
    expect(settingsRoute('slack')).toBe('#/settings/integrations/slack');
    expect(matchesSearch(entryFor('slack'), 'groups that mean me')).toBe(true);
  });

  it('keeps optional Google Workspace setup under Integrations and finds both apps', () => {
    expect(settingsRoute('google')).toBe('#/settings/integrations/google');
    expect(entryFor('google')).toMatchObject({ label: 'Google Workspace', group: 'Integrations' });
    expect(matchesSearch(entryFor('google'), 'Gmail')).toBe(true);
    expect(matchesSearch(entryFor('google'), 'Calendar')).toBe(true);
  });

  it('carries the workspace a link names, so a link can edit one the app is not showing', () => {
    expect(settingsLocationFromRoute('#/settings/workspace/ws-9/agents'))
      .toEqual({ section: 'ws-agents', workspaceId: 'ws-9' });
    expect(settingsLocationFromRoute('#/settings/workspace/agents'))
      .toEqual({ section: 'ws-agents', workspaceId: null });
  });

  it('escapes a workspace id that would otherwise split the path', () => {
    expect(settingsRoute('ws-account', 'a/b')).toBe('#/settings/workspace/a%2Fb/sign-in');
    expect(settingsLocationFromRoute(settingsRoute('ws-account', 'a/b')))
      .toEqual({ section: 'ws-account', workspaceId: 'a/b' });
  });

  it('leaves the section unset for a bare hash so the last-open page can be restored', () => {
    expect(settingsLocationFromRoute('#/settings')).toEqual({ section: null, workspaceId: null });
    expect(settingsLocationFromRoute('#/settings/')).toEqual({ section: null, workspaceId: null });
  });

  it('is not fooled by another route or an unknown page', () => {
    expect(settingsLocationFromRoute('#/home')).toBeNull();
    expect(settingsLocationFromRoute('#/workspaces/ws-1/settings')).toBeNull();
    expect(settingsLocationFromRoute('#/settings/agents/nonsense')).toEqual({ section: null, workspaceId: null });
  });

  it('finds provider actions at both account scopes and keeps API key setup global', () => {
    for (const query of ['Add Codex account', 'claude', 'Antigravity', 'DeepSeek', 'Check all']) {
      expect(matchesSearch(entryFor('models'), query)).toBe(true);
      expect(matchesSearch(entryFor('ws-agents'), query)).toBe(true);
    }
    expect(matchesSearch(entryFor('ws-agents'), 'Add API key')).toBe(false);
  });

  it('matches search on a row title, not only on the page label', () => {
    const github = entryFor('github');
    expect(matchesSearch(entryFor('general'), 'quiet')).toBe(true);
    expect(matchesSearch(entryFor('general'), 'background refresh')).toBe(true);
    expect(matchesSearch(github, 'quiet')).toBe(false);
    expect(matchesSearch(github, 'GitHub')).toBe(true);
    expect(matchesSearch(github, 'worktree')).toBe(false);
    expect(matchesSearch(github, '  ')).toBe(true);
  });

  it('leaves out iPhone access and Resources for work on a Cloud host, and the Remote server and chat too in the Mac’s window onto it', async () => {
    const mac = SETTINGS_ENTRIES.map(entry => entry.section);
    expect(mac).toEqual(expect.arrayContaining(['remote-access', 'remote-server', 'chat', 'resources']));
    const sections = async (bridge: object) => {
      vi.stubGlobal('window', { bridge });
      vi.resetModules();
      try { return (await import('./routes')).SETTINGS_ENTRIES.map(entry => entry.section); }
      finally {
        vi.unstubAllGlobals();
        vi.resetModules();
      }
    };
    expect(await sections({ client: true, clientHost: null })).toEqual(mac.filter(section => !['remote-access', 'resources'].includes(section)));
    expect(await sections({ client: true, clientHost: { name: 'Cloud host', server: 'shifting.example.com' } }))
      .toEqual(mac.filter(section => !['remote-access', 'remote-server', 'chat', 'resources'].includes(section)));
  });
});
