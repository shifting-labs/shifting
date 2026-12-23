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
import { isClientWindow, isMacHostWindow } from '../clientWindow';

/** Every page of the settings window, in sidebar order. */
export type SettingsSection =
  | 'profile'
  | 'usage'
  | 'resources'
  | 'general'
  | 'remote-access'
  | 'remote-server'
  | 'chat'
  | 'appearance'
  | 'browser'
  | 'shortcuts'
  | 'models'
  | 'mcp'
  | 'rules'
  | 'workflow'
  | 'features'
  | 'github'
  | 'gitlab'
  | 'jira'
  | 'google'
  | 'slack'
  | 'ws-repository'
  | 'ws-agents'
  | 'ws-account'
  | 'ws-advanced';

/** Account holds what is yours rather than how the app behaves; the nav draws it first, without a heading. */
export type SettingsGroup = 'Account' | 'App' | 'Agents' | 'Integrations' | 'Workspace';

export type SettingsEntry = {
  section: SettingsSection;
  group: SettingsGroup;
  label: string;
  /** The path segment after the group, e.g. `models` in `#/settings/agents/models`. */
  slug: string;
  /** Row titles this page renders, so the sidebar search can match a setting the user remembers by name. */
  rows: string[];
};

const GROUP_SLUGS: Record<SettingsGroup, string> = {
  Account: 'account',
  App: 'app',
  Agents: 'agents',
  Integrations: 'integrations',
  Workspace: 'workspace',
};

const MODEL_ROWS = ['Development', 'Review', 'Providers', 'Check all', 'Add Codex account', 'Add Claude account', 'Add Antigravity account', 'DeepSeek'];

const ALL_SETTINGS_ENTRIES: SettingsEntry[] = [
  { section: 'profile', group: 'Account', label: 'Profile', slug: 'profile', rows: ['Name', 'Photo', 'Signed in as you', 'GitHub', 'GitLab',
    'Google', 'Slack', 'Jira', 'Claude', 'Codex', 'Devices', 'iPhone'] },
  { section: 'usage', group: 'Account', label: 'Usage', slug: 'usage', rows: ['Plan limits', 'Tokens', 'Balance'] },
  { section: 'resources', group: 'Account', label: 'Resources', slug: 'resources', rows: ['CPU', 'Memory', 'Disk', 'Your time', 'Tasks', 'Free up disk space', 'This Mac', 'Load'] },
  { section: 'workflow', group: 'Agents', label: 'Workflow', slug: 'workflow', rows: ['Automation', 'Auto-Draft PR', 'Auto-CI fix', 'Auto-Review fix', 'Auto-merge', 'Auto-merge delay', 'CI repair agent'] },
  { section: 'features', group: 'Agents', label: 'Features', slug: 'features', rows: ['Today', 'Working days',
    "Use my calendar's busy times", 'Assistant', 'Enable Assistant', 'Assistant can start tasks', 'Assistant can answer tasks',
    'Assistant can change Epics and work items', 'Assistant can change pull requests', 'Focus window',
    'Voice', 'Enable dictation', 'Send when I stop talking', 'Countdown', 'Spoken language', 'Written language'] },
  {
    section: 'general',
    group: 'App',
    label: 'General',
    slug: 'general',
    rows: ['Setup guide', 'Focus breaks', 'Break reminders', 'Break companion', 'Chubby orange cat', 'Windows update', 'Focus time', 'Break time', 'Background refresh', 'Quiet hours',
      'Keep detailed task runtime', 'Lid closed', 'When you close the lid', 'Sleep permission', 'Keep recent activity', 'Clear history', 'Recent'],
  },
  { section: 'appearance', group: 'App', label: 'Appearance', slug: 'appearance', rows: ['Theme', 'Open from the work list'] },
  { section: 'remote-access', group: 'App', label: 'iPhone access', slug: 'iphone', rows: ['Remote access', 'iCloud', 'Pair an iPhone', 'Paired iPhones', 'Mac name'] },
  { section: 'remote-server', group: 'App', label: 'Remote server', slug: 'remote', rows: ['Invite or setup line', 'Add this Mac', 'Server address', 'Your email',
    'Waiting for you', 'Your devices', 'People', 'Invite someone', 'Invite codes'] },
  { section: 'chat', group: 'App', label: 'Chat', slug: 'chat', rows: ['Turn on chat', 'Rules', 'Email the admins', 'Who can message you', 'Who can send you friend requests',
    'Let people find you by GitHub username', 'Show when you’ve read a message', 'Cover offensive messages from people who aren’t friends', 'Blocked', 'Direct messages', 'Show message text in notifications'] },
  { section: 'browser', group: 'App', label: 'Browser', slug: 'browser', rows: ['Default web browser', 'Sign-in spaces', 'Links open in', 'Saved passwords', 'Offer to save passwords', 'Import passwords', 'Passkeys', 'Site permissions', 'Save files to', 'Ask where to save each file', 'History', 'Clear browsing data', 'Full screen behavior', 'Page zoom', 'Sleep unused pages'] },
  { section: 'shortcuts', group: 'App', label: 'Keyboard shortcuts', slug: 'shortcuts', rows: ['Navigation', 'Home', 'Workspaces', 'Circles', 'Recent', 'Pull requests', 'Assistant', 'Find', 'Task overview', 'Editor', 'Jira', 'Mail'] },
  {
    section: 'models',
    group: 'Agents',
    label: 'Models',
    slug: 'models',
    rows: [...MODEL_ROWS, 'API keys', 'Add API key'],
  },
  { section: 'mcp', group: 'Agents', label: 'MCP servers', slug: 'mcp', rows: ['Add server', 'Sign in', 'Sign out', 'Reconnect', 'Tools', 'Repositories'] },
  { section: 'rules', group: 'Agents', label: 'Rules', slug: 'rules', rows: ['What the Assistant does', 'What makes a pull request good', 'How you work', 'Add a rule',
    'Built in', 'Today’s picks', 'Read what people ask', 'Decide for me', 'Quiet finishes', 'Prepare reviews', 'Start on assigned issues', 'Merge when ready',
    'Hand off chores', 'Paste a rule file', 'Activate rule', 'Skills', 'Your instructions', 'Brief'] },
  {
    section: 'github',
    group: 'Integrations',
    label: 'GitHub',
    slug: 'github',
    rows: ['Account', 'PR details kept ready', 'Notification summaries'],
  },
  { section: 'gitlab', group: 'Integrations', label: 'GitLab', slug: 'gitlab', rows: ['Accounts', 'GitLab server', 'Personal access token'] },
  { section: 'google', group: 'Integrations', label: 'Google Workspace', slug: 'google', rows: ['Gmail', 'Calendar', 'Connector', 'Install', 'Repair', 'Accounts', 'Add account', 'Sign in', 'Reconnect', 'Remove'] },
  { section: 'jira', group: 'Integrations', label: 'Jira', slug: 'jira', rows: ['Accounts', 'Add account', 'Reconnect', 'Sites'] },
  { section: 'slack', group: 'Integrations', label: 'Slack', slug: 'slack', rows: ['Slack pages', 'Workspaces', 'Check now', 'DMs', 'Channels', 'Account', 'Sign in', 'Reconnect', 'Sign out', 'Groups that mean me'] },
  {
    section: 'ws-repository',
    group: 'Workspace',
    label: 'Repository',
    slug: 'repository',
    rows: ['Linked upstream', 'Related workspaces', 'Repo line', 'Default target branch'],
  },
  {
    section: 'ws-agents',
    group: 'Workspace',
    label: 'Model overrides',
    slug: 'agents',
    rows: MODEL_ROWS,
  },
  { section: 'ws-account', group: 'Workspace', label: 'Sign-in', slug: 'sign-in', rows: ['GitHub account', 'GitLab account'] },
  {
    section: 'ws-advanced',
    group: 'Workspace',
    label: 'Advanced',
    slug: 'advanced',
    rows: ['Unwatch workspace', 'Delete local data'],
  },
];

/**
 * Work on a Cloud host needs no iPhone access here, and shows no disk or load of this computer's; the window the Mac app opens onto
 * its host leaves the Remote server and chat to the Mac app too.
 */
const CLIENT_HIDDEN: ReadonlySet<SettingsSection> = new Set(['remote-access', 'resources', ...isMacHostWindow() ? ['remote-server', 'chat'] as const : []]);

export const SETTINGS_ENTRIES: SettingsEntry[] = isClientWindow() ? ALL_SETTINGS_ENTRIES.filter(entry => !CLIENT_HIDDEN.has(entry.section)) : ALL_SETTINGS_ENTRIES;

export const SETTINGS_GROUPS: SettingsGroup[] = ['Account', 'App', 'Agents', 'Integrations', 'Workspace'];

export function isWorkspaceSection(section: SettingsSection): boolean {
  return section.startsWith('ws-');
}

export function entryFor(section: SettingsSection): SettingsEntry {
  const entry = SETTINGS_ENTRIES.find(candidate => candidate.section === section);
  if (entry === undefined) throw new Error(`unknown settings section: ${section}`);
  return entry;
}

/**
 * Builds the hash for one page. A workspace page carries the workspace it
 * edits, so a link can send someone to another workspace's settings without
 * first switching the app to it.
 */
export function settingsRoute(section: SettingsSection, workspaceId?: string | null): string {
  const entry = entryFor(section);
  if (!isWorkspaceSection(section)) {
    return `#/settings/${GROUP_SLUGS[entry.group]}/${entry.slug}`;
  }
  return workspaceId
    ? `#/settings/workspace/${encodeURIComponent(workspaceId)}/${entry.slug}`
    : `#/settings/workspace/${entry.slug}`;
}

/**
 * Reads a settings hash. Returns null for anything that is not a settings
 * route, and a null section for a bare `#/settings` so the caller can restore
 * the last-open page instead of guessing one.
 */
export function settingsLocationFromRoute(hash: string): { section: SettingsSection | null; workspaceId: string | null } | null {
  const match = /^#\/settings(?:\/(.*))?$/.exec(hash.split('?')[0]);
  if (match === null) return null;
  const rest = (match[1] ?? '').split('/').filter(part => part.length > 0).map(decodeURIComponent);
  if (rest.length === 0) return { section: null, workspaceId: null };

  if (rest[0] === GROUP_SLUGS.Workspace) {
    // `workspace/<id>/<slug>` names a workspace; `workspace/<slug>` means the currently selected one.
    const slug = rest.length >= 3 ? rest[2] : rest[1];
    const workspaceId = rest.length >= 3 ? rest[1] : null;
    const entry = SETTINGS_ENTRIES.find(candidate => candidate.group === 'Workspace' && candidate.slug === slug);
    return entry === undefined ? { section: null, workspaceId: null } : { section: entry.section, workspaceId };
  }

  const entry = SETTINGS_ENTRIES.find(
    candidate => GROUP_SLUGS[candidate.group] === rest[0] && candidate.slug === rest[1],
  );
  return entry === undefined ? { section: null, workspaceId: null } : { section: entry.section, workspaceId: null };
}

/** Which page settings reopens on. Personal, this Mac, not worth a backend row. */
const LAST_SECTION_KEY = 'shifting.settings.section';

export function readLastSection(): SettingsSection {
  try {
    const stored = window.localStorage.getItem(LAST_SECTION_KEY);
    if (stored !== null && SETTINGS_ENTRIES.some(entry => entry.section === stored)) {
      return stored as SettingsSection;
    }
  }
  catch { /* a private window has no storage; the default is as good an answer */ }
  return 'models';
}

export function rememberSection(section: SettingsSection): void {
  try { window.localStorage.setItem(LAST_SECTION_KEY, section); }
  catch { /* storage is a convenience here, never a requirement */ }
}

/** Sidebar filtering: a page matches when its own label matches, or when one of its rows does. */
export function matchesSearch(entry: SettingsEntry, query: string): boolean {
  const trimmed = query.trim().toLowerCase();
  if (trimmed === '') return true;
  return entry.label.toLowerCase().includes(trimmed)
    || entry.group.toLowerCase().includes(trimmed)
    || entry.rows.some(row => row.toLowerCase().includes(trimmed));
}
