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
import { useEffect, useId, useRef, useState, type CSSProperties } from 'react';
import { Activity, BookOpen, ChevronRight, ExternalLink, Gauge, Settings, TriangleAlert } from 'lucide-react';
import Avatar from './Avatar';
import { ProviderIcon } from './agents/ProviderIcon';
import { useRunningTasks } from './agents/RunningTasks';
import { forecast } from './usage/forecast';
import { settingsRoute, type SettingsSection } from './settings/routes';
import { signIns, useUserProfile, type SignIn } from './settings/ProfilePage';
import type { ProviderUsageDto, UserProfileDto } from './types';
import './css/account-menu.css';

const GUIDE = 'https://shifting-labs.github.io/shifting/documentation.html';
const WIDTH = 292;

// A missing bridge method in a fixture throws at once; this turns that into a rejection like any other failed read.
const read = <T,>(call: () => Promise<T>): Promise<T> => Promise.resolve().then(call);
const settled = <T,>(result: PromiseSettledResult<T>): T | null => result.status === 'fulfilled' ? result.value : null;

/** Sign-ins that report themselves broken, read when the window opens or comes back to the front, at most once a minute. */
function useSignInProblems(): SignIn[] {
  const [problems, setProblems] = useState<SignIn[]>([]);
  useEffect(() => {
    let current = true;
    let last = 0;
    const check = () => {
      if (Date.now() - last < 60_000) return;
      last = Date.now();
      void Promise.allSettled([read(() => window.bridge.listHostingAccounts()), read(() => window.bridge.getGoogleStatus()),
        read(() => window.bridge.listJiraConnections()), read(() => window.bridge.getModelSettings())]).then(([hosting, google, jira, models]) => {
        if (!current) return;
        const rows = signIns({ hosting: settled(hosting) ?? [], google: settled(google), slack: null, jira: settled(jira) ?? [],
          providers: settled(models)?.providers ?? [], agents: settled(models)?.agents ?? [], companion: null });
        setProblems(rows.filter(row => row.problem !== null));
      });
    };
    check();
    window.addEventListener('focus', check);
    return () => { current = false; window.removeEventListener('focus', check); };
  }, []);
  return problems;
}

function Photo({ profile, size }: { profile: UserProfileDto | null; size: number }) {
  return profile === null
    ? <span className="account-photo" style={{ width: size, height: size }} aria-hidden="true" />
    : <Avatar login={profile.login} avatarUrl={profile.avatarUrl} size={size} className="account-photo" />;
}

/** You, at the foot of the left column: your photo opens what is yours and the app's settings. */
export function AccountButton({ github, onSettings }: { github: boolean; onSettings: () => void }) {
  const id = useId();
  const menu = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [position, setPosition] = useState<CSSProperties>({});
  const profile = useUserProfile(github);
  const problems = useSignInProblems();
  const name = profile === null ? 'Account' : profile.name ?? profile.login;
  const go = (section: SettingsSection) => { menu.current?.hidePopover(); window.location.hash = settingsRoute(section); };
  return <>
    <button type="button" className={`app-sidebar__item account-button${open ? ' is-active' : ''}`}
      title={profile === null ? 'Account' : `${name} · Account`}
      aria-label={`${profile === null ? 'Account' : `${name}, account`}${problems.length > 0 ? ', needs you' : ''}`}
      aria-expanded={open} aria-controls={id} aria-haspopup="dialog" popoverTarget={id}
      onClick={event => {
        const rect = event.currentTarget.getBoundingClientRect();
        const left = Math.min(rect.right + 6, window.innerWidth - WIDTH - 12);
        // It opens upward from the column's foot; with too little room above, it hangs down from the photo instead.
        setPosition(rect.bottom - 12 >= 360
          ? { left, bottom: Math.max(12, window.innerHeight - rect.bottom), maxHeight: rect.bottom - 12 }
          : { left, top: rect.top, maxHeight: window.innerHeight - rect.top - 12 });
      }}>
      <span aria-hidden="true"><Photo profile={profile} size={22} />{problems.length > 0 && <i className="account-dot" />}</span>
      <span className="app-sidebar__label">{name}</span>
    </button>
    <div ref={menu} id={id} popover="auto" role="dialog" aria-label="Account" className="account-menu" style={position}
      onToggle={event => setOpen(event.currentTarget.matches(':popover-open'))}>
      {open && <AccountMenu profile={profile} problems={problems} openSection={go}
        onSettings={() => { menu.current?.hidePopover(); onSettings(); }}
        onGuide={() => { menu.current?.hidePopover(); void read(() => window.bridge.openInAppBrowser(GUIDE)); }} />}
    </div>
  </>;
}

type Limit = { id: string; label: string; window: string; used: number; tone: string; verdict: string };

/** Each plan account's tightest limit: the one closest to running out, else the most used. */
function tightest(label: string, usage: ProviderUsageDto, now: number): Limit | null {
  const order = (tone: string) => tone === 'bad' ? 2 : tone === 'warn' ? 1 : 0;
  const limits = usage.windows.map(window => ({ window, result: forecast(window, now) }))
    .sort((a, b) => order(b.result.tone) - order(a.result.tone) || b.result.used - a.result.used);
  const first = limits[0];
  return first === undefined ? null
    : { id: usage.accountId, label, window: first.window.label, used: Math.round(first.result.used), tone: first.result.tone, verdict: first.result.verdict };
}

function AccountMenu({ profile, problems, openSection, onSettings, onGuide }: {
  profile: UserProfileDto | null;
  problems: SignIn[];
  openSection: (section: SettingsSection) => void;
  onSettings: () => void;
  onGuide: () => void;
}) {
  const [limits, setLimits] = useState<Limit[] | null>(null);
  const [checked, setChecked] = useState<number | null>(null);
  const [version, setVersion] = useState<string | null>(null);
  const running = useRunningTasks().filter(task => task.status === 'RUNNING').length;
  useEffect(() => {
    let current = true;
    void read(() => window.bridge.getAppVersion()).then(value => { if (current) setVersion(value.version); }, () => undefined);
    void read(() => window.bridge.getUsageAccounts()).then(async accounts => {
      const plans = accounts.filter(account => !account.id.startsWith('api-key-'));
      const usage = await Promise.all(plans.map(account => read(() => window.bridge.getProviderUsage(account.id)).catch(() => null)));
      if (!current) return;
      const now = Date.now();
      setLimits(plans.flatMap((account, index) => {
        const found = usage[index];
        const limit = found === null ? null : tightest(account.label, found, now);
        return limit === null ? [] : [limit];
      }));
      setChecked(usage.reduce((latest, found) => Math.max(latest, found === null ? 0 : Date.parse(found.checkedAt)), 0) || null);
    }).catch(() => { if (current) setLimits([]); });
    return () => { current = false; };
  }, []);
  return <>
    <button type="button" className="account-menu__item account-menu__me" onClick={() => openSection('profile')}>
      <Photo profile={profile} size={32} />
      <span className="account-menu__grow">
        <span className="account-menu__line">{profile === null ? 'Profile' : profile.name ?? profile.login}</span>
        <span className="account-menu__sub">{profile === null ? 'On this Mac' : `@${profile.login} · on this Mac`}</span>
      </span>
      <ChevronRight size={14} aria-hidden="true" />
    </button>
    {problems.map(problem => (
      <div key={problem.key} className="account-menu__alert" role="status">
        <TriangleAlert size={16} aria-hidden="true" />
        <div className="account-menu__grow">
          <div>{problem.name}</div>
          <div className="account-menu__sub account-menu__warn">{problem.problem}</div>
          <button type="button" className="account-menu__fix" onClick={() => openSection(problem.section)}>Reconnect</button>
        </div>
      </div>
    ))}
    <div className="account-menu__sep" />
    <button type="button" className="account-menu__item account-menu__usage" onClick={() => openSection('usage')}>
      <span className="account-menu__head"><Gauge size={16} aria-hidden="true" /><span className="account-menu__grow">Usage</span>
        {checked !== null && <span className="account-menu__sub">Checked {new Date(checked).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}</span>}</span>
      {limits === null ? <span className="account-menu__sub">Reading plan limits…</span>
        : limits.length === 0 ? <span className="account-menu__sub">No plan limits to show</span>
        : limits.map(limit => (
          <span key={limit.id} className="account-menu__limit">
            <ProviderIcon id={limit.id} />
            <span className="account-menu__cut">{limit.label}<span className="account-menu__sub"> · {limit.window}</span></span>
            <span className="account-menu__sub">{limit.used}%</span>
            <span className={`account-menu__bar${limit.tone === '' ? '' : ` is-${limit.tone}`}`}><span style={{ width: `${Math.min(100, limit.used)}%` }} /></span>
            {limit.tone !== '' && <span className={`account-menu__verdict is-${limit.tone}`}><TriangleAlert size={12} aria-hidden="true" />{limit.verdict}</span>}
          </span>
        ))}
    </button>
    <div className="account-menu__sep" />
    <button type="button" className="account-menu__item" onClick={() => openSection('resources')}>
      <Activity size={16} aria-hidden="true" /><span className="account-menu__grow">Resources</span>
      {running > 0 && <span className="account-menu__sub">{running} {running === 1 ? 'task' : 'tasks'} running</span>}
    </button>
    <button type="button" className="account-menu__item" onClick={onSettings}>
      <Settings size={16} aria-hidden="true" /><span className="account-menu__grow">Settings</span><kbd className="account-menu__kbd">⌘,</kbd>
    </button>
    <div className="account-menu__sep" />
    <button type="button" className="account-menu__item" onClick={onGuide}>
      <BookOpen size={16} aria-hidden="true" /><span className="account-menu__grow">Guide</span><ExternalLink size={14} aria-hidden="true" />
    </button>
    {version !== null && <div className="account-menu__version">Shifting {version}</div>}
  </>;
}
