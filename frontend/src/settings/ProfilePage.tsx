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
import { useEffect, useState, type ReactNode } from 'react';
import { Bot, ChevronRight, CircleUser, ExternalLink, Laptop, Smartphone } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { GoogleMark } from '@shifting/google/renderer';
import type { GoogleStatus } from '@shifting/google/contracts';
import { JiraIcon } from '@shifting/jira/renderer';
import type { JiraConnection } from '@shifting/jira/contracts';
import Avatar from '../Avatar';
import { HostMark } from '../RepoAvatar';
import { SlackMark } from '../slack/SlackMark';
import { ProviderIcon, providerBrand } from '../agents/ProviderIcon';
import type { CompanionView } from '../companion/contracts';
import type { AgentModelSettingDto, HostingConnectionDto, ModelProviderDto, SlackViewDto, UserProfileDto } from '../types';
import { settingsRoute, type SettingsSection } from './routes';
import { isClientWindow } from '../clientWindow';

/** The person GitHub says is signed in; null while unknown, or with no GitHub sign-in. */
export function useUserProfile(enabled = true): UserProfileDto | null {
  const [profile, setProfile] = useState<UserProfileDto | null>(null);
  useEffect(() => {
    if (!enabled) return;
    let current = true;
    // The column shows this everywhere, so a fixture's bridge without the call must not throw in the effect.
    Promise.resolve().then(() => window.bridge.getUserProfile()).then(value => { if (current) setProfile(value); }, () => undefined);
    return () => { current = false; };
  }, [enabled]);
  return profile;
}

/** What the settings pages already read about each sign-in. */
export type ProfileReads = {
  hosting: HostingConnectionDto[];
  google: GoogleStatus | null;
  slack: SlackViewDto | null;
  jira: JiraConnection[];
  providers: ModelProviderDto[];
  /** What each kind of work is set to use; a signed-out account matters only when it is one of these. */
  agents: AgentModelSettingDto[];
  companion: CompanionView | null;
};

export type SignIn = { key: string; name: string; icon: ReactNode; accounts: string; section: SettingsSection; problem: string | null };

/**
 * One row per service Shifting is signed in to as you. A problem shows only where the service already reports one;
 * Slack's sign-in is known only after an agent checks it, so its page alone says when it expired.
 */
export function signIns(reads: ProfileReads): SignIn[] {
  const rows: SignIn[] = [];
  for (const gitlab of [false, true]) {
    const accounts = reads.hosting.filter(connection => (connection.instance.provider === 'GITLAB') === gitlab);
    if (accounts.length === 0) continue;
    const lost = accounts.find(connection => !connection.connected);
    rows.push({ key: gitlab ? 'gitlab' : 'github', name: gitlab ? 'GitLab' : 'GitHub', icon: <HostMark gitlab={gitlab} size={16} />,
      accounts: accounts.map(connection => connection.account.login).join(', '), section: gitlab ? 'gitlab' : 'github',
      problem: lost === undefined ? null : `Sign-in expired · ${lost.account.login}` });
  }
  const google = reads.google?.accounts ?? [];
  if (google.length > 0) {
    const lost = google.find(account => account.state !== 'READY');
    rows.push({ key: 'google', name: 'Google Workspace', icon: <GoogleMark size={16} />, accounts: google.map(account => account.email).join(', '),
      section: 'google', problem: lost === undefined ? null : `${lost.state === 'BLOCKED' ? 'Blocked' : 'Sign-in expired'} · ${lost.email}` });
  }
  const slack = (reads.slack?.workspaces ?? []).flatMap(workspace => workspace.profile === null || workspace.profile.workspace === '' ? [] : [workspace.profile.workspace]);
  if (slack.length > 0) rows.push({ key: 'slack', name: 'Slack', icon: <SlackMark size={16} />, accounts: slack.join(', '), section: 'slack', problem: null });
  if (reads.jira.length > 0) {
    const sites = [...new Set(reads.jira.flatMap(connection => connection.sites.map(site => site.name)))];
    const lost = reads.jira.find(connection => connection.state === 'error');
    rows.push({ key: 'jira', name: 'Jira', icon: <JiraIcon size={16} />,
      accounts: sites.length > 0 ? sites.join(', ') : reads.jira.map(connection => connection.account?.displayName ?? connection.tokenEmail ?? 'Jira account').join(', '),
      section: 'jira', problem: lost === undefined ? null : `Needs reconnecting · ${lost.account?.displayName ?? lost.sites[0]?.name ?? 'Jira'}` });
  }
  // Agent accounts every repository can use, one row per agent: the default lane ("Claude Code", "Codex") and named
  // accounts ("Claude · Work") together. API keys are keys, not sign-ins. A CLI that is installed but signed out counts
  // only while some kind of work is set to use it; otherwise it is neither yours nor a problem.
  const used = new Set(reads.agents.map(agent => agent.configId));
  const families = new Map<string, ModelProviderDto[]>();
  for (const provider of reads.providers) {
    const brand = providerBrand(provider.id);
    if (provider.workspaceId != null || provider.id.startsWith('api-key-') || brand === 'deepseek'
      || provider.readiness === 'CLI_MISSING' || provider.readiness === 'UNSUPPORTED'
      || (provider.readiness === 'AUTHENTICATION_REQUIRED' && !used.has(provider.id))) continue;
    const family = brand === 'claude' ? 'Claude' : brand === 'openai' ? 'Codex' : provider.label.split(' · ')[0];
    families.set(family, [...(families.get(family) ?? []), provider]);
  }
  const accountName = (provider: ModelProviderDto) => provider.label.includes(' · ') ? provider.label.slice(provider.label.indexOf(' · ') + 3) : 'Default';
  for (const [family, providers] of families) {
    const lost = providers.find(provider => provider.readiness === 'AUTHENTICATION_REQUIRED');
    const icon = providerBrand(providers[0].id) === null ? <Bot size={16} /> : <ProviderIcon id={providers[0].id} size={16} />;
    rows.push({ key: `agent-${family}`, name: family, icon, accounts: providers.map(accountName).join(', '),
      section: 'models', problem: lost === undefined ? null : `Sign in needed · ${accountName(lost)}` });
  }
  return rows;
}

const relative = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });
function seen(at: number, now: number): string {
  const minutes = Math.round((at - now) / 60_000);
  if (minutes > -60) return relative.format(minutes, 'minute');
  if (minutes > -24 * 60) return relative.format(Math.round(minutes / 60), 'hour');
  return relative.format(Math.round(minutes / (24 * 60)), 'day');
}

/** Profile, the first page of the Account window: who you are, what Shifting is signed in to as you, and your devices. */
export default function ProfilePage() {
  const [reads, setReads] = useState<ProfileReads | null>(null);
  // Only a GitHub sign-in has a GitHub profile to read; a GitLab-only setup never asks GitHub.
  const profile = useUserProfile(reads?.hosting.some(connection => connection.instance.provider !== 'GITLAB') === true);
  useEffect(() => {
    let current = true;
    void Promise.allSettled([
      window.bridge.listHostingAccounts(), window.bridge.getGoogleStatus(), window.bridge.getSlack(),
      window.bridge.listJiraConnections(), window.bridge.getModelSettings(), window.bridge.readCompanion(),
    ]).then(([hosting, google, slack, jira, models, companion]) => {
      if (!current) return;
      const value = <T,>(result: PromiseSettledResult<T>): T | null => result.status === 'fulfilled' ? result.value : null;
      setReads({ hosting: value(hosting) ?? [], google: value(google), slack: value(slack), jira: value(jira) ?? [],
        providers: value(models)?.providers ?? [], agents: value(models)?.agents ?? [], companion: value(companion) });
    });
    return () => { current = false; };
  }, []);
  return <ProfileView profile={profile} reads={reads} now={Date.now()} />;
}

export function ProfileView({ profile, reads, now }: { profile: UserProfileDto | null; reads: ProfileReads | null; now: number }) {
  const rows = reads === null ? [] : signIns(reads);
  const phones = reads?.companion?.phones ?? [];
  const link = (key: string, section: SettingsSection, tile: ReactNode, title: string, sub: ReactNode, warn = false) => (
    <a key={key} className="setw-row profile-link" href={settingsRoute(section)}>
      <span className={`setw-tile${warn ? ' is-warning' : ''}`} aria-hidden="true">{tile}</span>
      <span className="setw-row-main"><span className="setw-row-title">{title}</span><span className="setw-row-sub profile-sub">{sub}</span></span>
      <ChevronRight className="profile-chevron" size={16} aria-hidden="true" />
    </a>
  );
  return (
    <div className="setw-page profile-page">
      <h1>Profile</h1>
      <div className="profile-me">
        {profile === null
          ? <span className="profile-me__blank" aria-hidden="true"><CircleUser size={32} /></span>
          : <Avatar login={profile.login} avatarUrl={profile.avatarUrl} size={64} className="profile-me__photo" />}
        <div className="profile-me__text">
          <div className="profile-me__name">{profile === null ? 'You' : profile.name ?? profile.login}</div>
          <div className="setw-row-sub">{profile === null ? 'Your account lives on this Mac' : `@${profile.login} on GitHub · your account lives on this Mac`}</div>
        </div>
        {profile !== null && (
          <Button variant="outline" size="sm" type="button" onClick={() => void window.bridge.openInAppBrowser(new URL('/settings/profile', profile.htmlUrl).toString())}>
            Edit on GitHub<ExternalLink size={14} aria-hidden="true" />
          </Button>
        )}
      </div>
      <section aria-label="Signed in as you">
        <div className="setw-section"><span className="setw-section-title">Signed in as you</span></div>
        <div className="setw-card">
          {reads === null ? <div className="setw-row-empty">Reading your sign-ins…</div>
            : rows.length === 0 ? <div className="setw-row-empty">Nothing is signed in yet. Integrations below add GitHub, Google, Slack and Jira.</div>
            : rows.map(row => link(row.key, row.section, row.icon, row.name,
              row.problem === null ? row.accounts : <span className="profile-warn">{row.problem}</span>, row.problem !== null))}
        </div>
      </section>
      {!isClientWindow() && <section aria-label="Devices">
        <div className="setw-section"><span className="setw-section-title">Devices</span></div>
        <div className="setw-card">
          {link('mac', 'remote-access', <Laptop size={16} />, reads?.companion?.macName ?? 'This Mac', 'This Mac')}
          {phones.map(phone => link(phone.grantID, 'remote-access', <Smartphone size={16} />, phone.name,
            phone.reachedAt === null ? 'Paired' : `Paired · seen ${seen(phone.reachedAt, now)}`))}
        </div>
      </section>}
    </div>
  );
}
