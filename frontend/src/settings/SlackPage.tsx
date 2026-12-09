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
import { Button } from '@shifting/ui/slate';
import { AlertTriangle, Check, LoaderCircle, LogOut, X } from 'lucide-react';
import { useEffect, useRef, useState, type KeyboardEvent } from 'react';
import type { McpLaneDto, SlackViewDto } from '../types';
import { errorMessage } from '../errorMessage';
import { SlackMark } from '../slack/SlackMark';
import { SettingsCard } from './primitives';
import { settingsRoute } from './routes';
import { useMcpLanes } from './mcpLanes';
import '../css/slack-card.css';
import '../css/slack-settings.css';

export type SlackAction = 'Sign in' | 'Reconnect' | 'Sign out' | 'Cancel' | 'Try again' | 'Open Models';

export type SlackAccountRow = {
  title: string;
  sub: string;
  tile: 'slack' | 'warn' | 'busy';
  signedIn: boolean;
  /** The first is the row's main action. */
  actions: SlackAction[];
};

/** What the account row says for the Messages account's sign-in, before anything was checked too. */
export function slackAccountRow(view: SlackViewDto, lane: McpLaneDto | undefined, checking: boolean): SlackAccountRow {
  const row = (title: string, sub: string, tile: SlackAccountRow['tile'], actions: SlackAction[] = [], signedIn = false) => ({ title, sub, tile, actions, signedIn });
  if (!view.claude) return row('Slack needs a Claude model', `Messages uses ${view.laneLabel}. Slack works with Claude only.`, 'warn', ['Open Models']);
  if (view.serverId === null) return row('Slack is missing', 'One of your MCP servers already uses the name Slack. Rename it in MCP servers.', 'warn');
  const found = lane?.servers.find(server => server.serverId === view.serverId);
  if (lane?.unavailable != null) return row(`${view.laneLabel} is not ready`, lane.unavailable, 'warn', ['Try again']);
  if (checking || found === undefined) return row('Checking Slack', `With ${view.laneLabel}`, 'busy');
  const who = view.profile === null ? null : [view.profile.name, view.profile.workspace].filter(part => part !== '').join(' · ');
  switch (found.state) {
    case 'CONNECTED':
      return view.profile === null
        ? row('Signed in', 'Reading who you are in Slack', 'busy', ['Reconnect', 'Sign out'], true)
        : row(`Signed in as ${view.profile.name}`, [view.profile.workspace, `with ${view.laneLabel}`].filter(part => part !== '').join(' · '), 'slack',
          ['Reconnect', 'Sign out'], true);
    case 'SIGN_IN_NEEDED':
      return who === null
        ? row('Not signed in', `Sign in through ${view.laneLabel} to get Slack messages that need you on Home.`, 'slack', ['Sign in'])
        : row('Sign-in expired', who, 'warn', ['Reconnect', 'Sign out']);
    case 'WAITING': return row('Waiting for the browser', 'Finish signing in to Slack on the page that opened.', 'busy', ['Cancel']);
    case 'FAILED': return row('Slack could not be reached', found.detail ?? 'Try again in a moment.', 'warn', ['Try again']);
    case 'UNKNOWN': return row('Not checked yet', `With ${view.laneLabel}`, 'slack', ['Try again']);
  }
}

export default function SlackPage() {
  const [view, setView] = useState<SlackViewDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const { lanes, error: laneError, act, recheck, isChecking } = useMcpLanes(view === null || view.serverId === null || !view.claude ? null : [view.serverId], view?.laneId);
  const reading = useRef(false);

  useEffect(() => {
    window.bridge.getSlack().then(setView, failure => setError(errorMessage(failure)));
  }, []);

  const lane = lanes?.find(entry => entry.laneId === view?.laneId);
  const state = lane?.servers.find(server => server.serverId === view?.serverId)?.state;
  // A sign-in that just finished names no one yet; Slack's own profile says who it is.
  useEffect(() => {
    if (state !== 'CONNECTED' || view === null || view.profile !== null || reading.current) return;
    reading.current = true;
    window.bridge.readSlackProfile().then(setView, failure => setError(errorMessage(failure))).finally(() => { reading.current = false; });
  }, [state, view]);

  if (view === null) {
    return <div className="setw-page"><h1>Slack</h1>{error !== null && <div className="setw-error" role="alert">{error}</div>}</div>;
  }
  const row = slackAccountRow(view, lane, view.serverId !== null && isChecking(view.serverId, view.laneId));
  const serverId = view.serverId;

  const run = async (action: SlackAction) => {
    setError(null);
    if (action === 'Open Models') {
      window.location.hash = settingsRoute('models');
      return;
    }
    if (serverId === null) return;
    setBusy(true);
    try {
      if (action === 'Sign out') {
        setView(await window.bridge.signOutSlack());
        await recheck([serverId], view.laneId);
      }
      else if (action === 'Try again') await recheck([serverId], view.laneId);
      else await act(serverId, view.laneId, action === 'Cancel' ? 'Cancel' : 'Sign in');
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setBusy(false);
    }
  };

  const saveGroups = async (groups: string[]) => {
    setError(null);
    try {
      setView(await window.bridge.saveSlackGroups(groups));
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
  };

  const shown = error ?? laneError;
  return (
    <div className="setw-page slack-settings">
      <h1>Slack</h1>
      {shown !== null && <div className="setw-error" role="alert">{shown}</div>}

      <div className="setw-section"><span className="setw-section-title">Account</span></div>
      <SettingsCard>
        <div className="setw-row">
          <span className={`slack-tile${row.tile === 'warn' ? ' is-warn' : ''}`}>
            {row.tile === 'warn' ? <AlertTriangle size={16} aria-hidden="true" />
              : row.tile === 'busy' ? <LoaderCircle size={16} className="slack-spin" aria-hidden="true" /> : <SlackMark size={16} />}
          </span>
          <div className="setw-row-main">
            <div className="setw-row-title">{row.signedIn && row.tile === 'slack' && <Check size={14} className="slack-ok" aria-hidden="true" />}{row.title}</div>
            <div className="setw-row-sub">{row.sub}</div>
          </div>
          {row.actions.length > 0 && (
            <div className="setw-row-controls">
              {row.actions.map((action, index) => (
                <Button key={action} type="button" size="sm" className="setw-btn" disabled={busy}
                  variant={action === 'Sign out' ? 'ghost' : index === 0 && !row.signedIn ? 'default' : 'outline'} onClick={() => void run(action)}>
                  {action === 'Sign out' && <LogOut size={14} aria-hidden="true" />}{action}
                </Button>
              ))}
            </div>
          )}
        </div>
      </SettingsCard>

      <div className="setw-section"><span className="setw-section-title">Groups that mean me</span></div>
      <SettingsCard>
        <div className="setw-row">
          <GroupHandles groups={view.groups} onChange={groups => void saveGroups(groups)} />
        </div>
      </SettingsCard>
      <p className="slack-note">Slack doesn’t tell Shifting which groups you’re in, so type their handles here. A message that mentions one becomes a card.</p>
    </div>
  );
}

function GroupHandles({ groups, onChange }: { groups: string[]; onChange: (groups: string[]) => void }) {
  const [draft, setDraft] = useState('');
  const add = () => {
    const handles = draft.split(/[\s,]+/).map(handle => handle.trim()).filter(handle => handle !== '' && handle !== '@');
    setDraft('');
    if (handles.length > 0) onChange([...groups, ...handles]);
  };
  const onKey = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter' || event.key === ',') {
      event.preventDefault();
      add();
    }
    else if (event.key === 'Backspace' && draft === '' && groups.length > 0) onChange(groups.slice(0, -1));
  };
  return (
    <div className="slack-groups">
      <label className="slack-sr" htmlFor="slack-group-input">Add a group handle</label>
      {groups.map(group => (
        <span key={group} className="slack-chip">
          {group}
          <Button type="button" variant="ghost" size="icon-xs" aria-label={`Remove ${group}`} onClick={() => onChange(groups.filter(entry => entry !== group))}>
            <X aria-hidden="true" />
          </Button>
        </span>
      ))}
      <input id="slack-group-input" className="slack-group-input" value={draft} placeholder="Add a group, like @oncall"
        onChange={event => setDraft(event.target.value)} onKeyDown={onKey} onBlur={add} />
    </div>
  );
}
