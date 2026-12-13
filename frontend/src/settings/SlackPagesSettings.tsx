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
import { Fragment, useCallback, useEffect, useMemo, useState } from 'react';
import { Button } from '@shifting/ui/slate';
import { ChevronRight, EyeOff, Hash, Lock, Radio, RotateCw, Search } from 'lucide-react';
import type { InAppBrowserState, SlackGroupChannelDto, SlackGroupChannelRule, SlackGroupDay, SlackGroupReach, SlackGroupWorkspaceDto } from '../types';
import { relativeTime } from '@shifting/ui/relativeTime';
import { WorkspaceTile as Tile } from '../BrowserGroup';
import { pageTeam } from '../browserGroups';
import { useBrowserState } from './useBrowserState';
import '../css/slack-group-settings.css';

const REACH: Record<SlackGroupReach, string> = { EVERY_MESSAGE: 'Every message', MENTIONS: 'Mentions only', CATCH_UP: 'Catch-up', OFF: 'Off' };
const DAYS: [SlackGroupDay, string][] = [['MONDAY', 'Mo'], ['TUESDAY', 'Tu'], ['WEDNESDAY', 'We'], ['THURSDAY', 'Th'], ['FRIDAY', 'Fr'], ['SATURDAY', 'Sa'], ['SUNDAY', 'Su']];
const EVERY = [2, 15, 60, 0];
type Filter = SlackGroupReach | 'ALL';
const OUTSIDE = 'Pages outside groups';
const NO_PAGE = 'Without a page';

function message(cause: unknown): string {
  return cause instanceof Error ? cause.message : 'Unable to change Slack settings.';
}

/** A row of choices, one of them on. */
function Choices<T extends string | number>({ label, value, options, onPick }: { label: string; value: T; options: [T, string][]; onPick: (value: T) => void }) {
  return <span className="sgs-seg" role="radiogroup" aria-label={label}>
    {options.map(([option, name]) => <button key={String(option)} type="button" role="radio" aria-checked={option === value}
      className={option === value ? 'is-on' : ''} onClick={() => onPick(option)}>{name}</button>)}
  </span>;
}

/** What a kind of DM brings to Home. */
function ReachSelect({ label, value, onPick, catchUp = false }: { label: string; value: SlackGroupReach; onPick: (value: SlackGroupReach) => void; catchUp?: boolean }) {
  return <select className="sgs-select" aria-label={label} value={value} onChange={event => onPick(event.target.value as SlackGroupReach)}>
    {(Object.keys(REACH) as SlackGroupReach[]).filter(reach => catchUp || reach !== 'CATCH_UP').map(reach => <option key={reach} value={reach}>{REACH[reach]}</option>)}
  </select>;
}

/** Each workspace under the group whose Slack page shows it, then Slack pages outside groups, then workspaces with no page. */
function placed(workspaces: SlackGroupWorkspaceDto[], browser: InAppBrowserState | null): { name: string; workspaces: SlackGroupWorkspaceDto[] }[] {
  const pages = browser?.tabs.filter(tab => tab.type === 'slack' && !tab.private) ?? [];
  const groups = browser?.spaces.filter(space => space.group) ?? [];
  const place = (team: string) => {
    const page = pages.find(tab => pageTeam(tab.url) === team);
    return page === undefined ? NO_PAGE : groups.find(space => space.id === page.spaceId)?.name ?? OUTSIDE;
  };
  return [...new Set([...groups.map(space => space.name), OUTSIDE, NO_PAGE])]
    .map(name => ({ name, workspaces: workspaces.filter(found => place(found.team) === name) }))
    .filter(section => section.workspaces.length > 0);
}

function Heading() {
  return <div className="setw-section">
    <span className="setw-section-title">Slack pages</span>
    <span className="setw-section-note">Every page whose type is Slack. Shifting reads them and brings what needs you to Home.</span>
  </div>;
}

/**
 * Settings → Slack: each signed-in workspace under the group that holds its page, live while a Slack page shows it or
 * checked on its schedule, then the picked workspace's DMs, team mentions and channels, with what each brings to Home.
 */
export default function SlackPagesSettings() {
  const [error, setError] = useState<string | null>(null);
  const onError = useCallback((text: string) => setError(text), []);
  const browser = useBrowserState(() => {});
  const [workspaces, setWorkspaces] = useState<SlackGroupWorkspaceDto[] | null>(null);
  const [picked, setPicked] = useState<string | null>(null);
  const [channels, setChannels] = useState<SlackGroupChannelDto[] | null>(null);
  const [find, setFind] = useState('');
  const [filter, setFilter] = useState<Filter>('ALL');
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [bulk, setBulk] = useState<SlackGroupReach>('MENTIONS');
  const [checking, setChecking] = useState(false);
  const read = useCallback(() => window.bridge.getSlackGroupSettings().then(setWorkspaces, cause => onError(message(cause))), [onError]);
  useEffect(() => { void read(); }, [read]);
  const workspace = workspaces?.find(found => found.team === picked) ?? workspaces?.[0] ?? null;
  useEffect(() => {
    setChannels(null);
    setSelected(new Set());
    if (workspace === null) return;
    void window.bridge.listSlackGroupChannels(workspace.team).then(setChannels, cause => { setChannels([]); onError(message(cause)); });
  }, [workspace?.team, onError]); // eslint-disable-line react-hooks/exhaustive-deps
  const change = (team: string, next: Parameters<typeof window.bridge.updateSlackGroupSettings>[1]) =>
    void window.bridge.updateSlackGroupSettings(team, next).then(read, cause => onError(message(cause)));
  const rule = (channel: string): SlackGroupChannelRule => workspace?.channels[channel] ?? { reach: 'MENTIONS', days: [] };
  const counts = useMemo(() => {
    const all = channels ?? [];
    const by = (reach: SlackGroupReach) => all.filter(channel => (workspace?.channels[channel.id]?.reach ?? 'MENTIONS') === reach).length;
    return { ALL: all.length, MENTIONS: by('MENTIONS'), EVERY_MESSAGE: by('EVERY_MESSAGE'), CATCH_UP: by('CATCH_UP'), OFF: by('OFF') };
  }, [channels, workspace]);
  if (workspaces === null) return <div className="sgs" aria-busy="true" />;
  if (workspace === null) {
    return <div className="sgs"><Heading />
      <p className="sgs-muted">Set a page's type to Slack and sign in there, and its workspace shows here.</p>
      {error !== null && <div className="setw-error" role="alert">{error}</div>}
    </div>;
  }
  const words = find.trim().toLowerCase();
  const shown = (channels ?? []).filter(channel => (filter === 'ALL' || rule(channel.id).reach === filter) && channel.name.toLowerCase().includes(words));
  const setChannel = (id: string, next: SlackGroupChannelRule) => change(workspace.team, { channels: { [id]: next } });
  const pickReach = (id: string, reach: SlackGroupReach) => setChannel(id, { reach, days: reach === 'CATCH_UP' ? rule(id).days.length > 0 ? rule(id).days : ['MONDAY'] : [] });
  const apply = () => {
    change(workspace.team, { channels: Object.fromEntries([...selected].map(id => [id, { reach: bulk, days: bulk === 'CATCH_UP' ? ['MONDAY'] as SlackGroupDay[] : [] }])) });
    setSelected(new Set());
  };
  const allShown = shown.length > 0 && shown.every(channel => selected.has(channel.id));
  return <div className="sgs">
    <Heading />
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    <div className="sgs-body">
      <section className="sgs-workspaces" aria-label="Workspaces">
        <div className="sgs-row"><h3>Workspaces</h3><span className="sgs-muted sgs-grow">{workspaces.length} signed in</span>
          <Button variant="outline" size="sm" type="button" disabled={checking}
            onClick={() => { setChecking(true); void window.bridge.checkSlack().then(read, cause => onError(message(cause))).finally(() => setChecking(false)); }}>
            <RotateCw size={14} aria-hidden="true" />{checking ? 'Checking…' : 'Check now'}
          </Button>
        </div>
        <div className="sgs-box">
          {placed(workspaces, browser).map(section => <Fragment key={section.name}>
            <div className="sgs-place">{section.name}</div>
            {section.workspaces.map(found => <div key={found.team} className={`sgs-workspace${found.team === workspace.team ? ' is-on' : ''}`}>
              <button type="button" className="sgs-workspace__pick" onClick={() => setPicked(found.team)} aria-current={found.team === workspace.team}>
                <Tile name={found.name} />
                <span className="sgs-workspace__name">{found.name}</span>
                <span className="sgs-muted" title="Last checked">{found.checkedAt === null ? '' : relativeTime(found.checkedAt)}</span>
                <ChevronRight size={14} aria-hidden="true" className="sgs-muted" />
              </button>
              {found.live
                ? <span className="sgs-live"><Radio size={14} aria-hidden="true" />Live<span className="sgs-muted">· has a page</span></span>
                : <Choices label={`Check ${found.name} every`} value={found.everyMinutes} onPick={everyMinutes => change(found.team, { everyMinutes })}
                  options={EVERY.map(minutes => [minutes, minutes === 0 ? 'Off' : `${minutes} min`])} />}
            </div>)}
          </Fragment>)}
        </div>
        <p className="sgs-muted">A workspace with a Slack page is live. Others are checked on their schedule.</p>
      </section>
      <section className="sgs-detail" aria-label={workspace.name}>
        <div className="sgs-row"><Tile name={workspace.name} /><h3>{workspace.name}</h3>{channels !== null && <span className="sgs-muted">{channels.length} channels</span>}</div>
        <div className="sgs-row sgs-wrap">
          <label className="sgs-row">DMs<ReachSelect label="DMs" value={workspace.dms} onPick={dms => change(workspace.team, { dms })} /></label>
          <label className="sgs-row">Multi-person DMs<ReachSelect label="Multi-person DMs" value={workspace.mpims} onPick={mpims => change(workspace.team, { mpims })} /></label>
        </div>
        <div className="sgs-row sgs-wrap">
          <span>Team mentions</span>
          {workspace.mentions.length === 0 ? <span className="sgs-muted">None</span> : workspace.mentions.map(mention => <span key={mention.id} className="sgs-handle">@{mention.handle}</span>)}
          <span className="sgs-muted">From Slack · count as mentions of you</span>
        </div>
        <div className="sgs-row sgs-wrap">
          <label className="sgs-find"><Search size={14} aria-hidden="true" /><input value={find} placeholder="Find a channel" aria-label="Find a channel" onChange={event => setFind(event.target.value)} /></label>
          {(['ALL', 'MENTIONS', 'EVERY_MESSAGE', 'CATCH_UP', 'OFF'] as Filter[]).map(option => <button key={option} type="button" aria-pressed={filter === option}
            className={`sgs-chip${filter === option ? ' is-on' : ''}`} onClick={() => setFilter(option)}>{option === 'ALL' ? 'All' : REACH[option]}<span>{counts[option]}</span></button>)}
        </div>
        <div className="sgs-box sgs-table" role="table" aria-label="Channels">
          {selected.size > 0 && <div className="sgs-trow is-head">
            <input type="checkbox" aria-label="Select all shown" checked={allShown} onChange={() => setSelected(allShown ? new Set() : new Set(shown.map(channel => channel.id)))} />
            <span className="sgs-grow">{selected.size} selected</span>
            <span className="sgs-muted">Set to</span>
            <Choices label="Set to" value={bulk} onPick={setBulk} options={(Object.keys(REACH) as SlackGroupReach[]).map(reach => [reach, REACH[reach]])} />
            <Button size="sm" type="button" onClick={apply}>Apply to {selected.size}</Button>
          </div>}
          <div className="sgs-trow is-head" role="row">
            {selected.size === 0 && <input type="checkbox" aria-label="Select all shown" checked={false} onChange={() => setSelected(new Set(shown.map(channel => channel.id)))} />}
            <span className="sgs-grow" role="columnheader">Channel</span><span className="sgs-reach" role="columnheader">Reaches Home</span><span className="sgs-how" role="columnheader">How often</span>
          </div>
          {channels === null && <div className="sgs-trow sgs-muted">Reading the channels…</div>}
          {shown.map(channel => {
            const current = rule(channel.id);
            return <div key={channel.id} role="row" className={`sgs-trow${selected.has(channel.id) ? ' is-on' : ''}`}>
              <input type="checkbox" aria-label={`Select ${channel.name}`} checked={selected.has(channel.id)}
                onChange={() => setSelected(set => { const next = new Set(set); if (next.has(channel.id)) next.delete(channel.id); else next.add(channel.id); return next; })} />
              <span className="sgs-grow sgs-row" role="cell">
                {channel.private ? <Lock size={13} aria-label="Private" className="sgs-muted" /> : <Hash size={13} aria-hidden="true" className="sgs-muted" />}
                <span className="sgs-cut">{channel.name}</span>
              </span>
              <span className="sgs-reach" role="cell"><ReachSelect label={`${channel.name} reaches Home`} value={current.reach} catchUp onPick={reach => pickReach(channel.id, reach)} /></span>
              <span className="sgs-how" role="cell">
                {current.reach === 'CATCH_UP'
                  ? DAYS.map(([day, short]) => <button key={day} type="button" aria-pressed={current.days.includes(day)} className={`sgs-day${current.days.includes(day) ? ' is-on' : ''}`}
                    aria-label={`${channel.name} on ${day.toLowerCase()}`} disabled={current.days.length === 1 && current.days.includes(day)}
                    onClick={() => setChannel(channel.id, { reach: 'CATCH_UP', days: current.days.includes(day) ? current.days.filter(other => other !== day) : [...current.days, day] })}>{short}</button>)
                  : current.reach === 'OFF' ? <span className="sgs-muted sgs-row"><EyeOff size={14} aria-hidden="true" />Not read</span>
                    : workspace.live ? <span className="sgs-live"><Radio size={14} aria-hidden="true" />Live</span>
                      : <span className="sgs-muted">{workspace.everyMinutes === 0 ? 'Not checked' : `Every ${workspace.everyMinutes} min`}</span>}
              </span>
            </div>;
          })}
        </div>
      </section>
    </div>
  </div>;
}
