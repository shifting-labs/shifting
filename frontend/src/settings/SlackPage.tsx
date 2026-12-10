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
import { Fragment, useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import type { McpLaneDto, SlackViewDto, SlackWorkspaceDto } from '../types';
import { ConfirmDialog } from '../ConfirmDialog';
import { errorMessage } from '../errorMessage';
import { SlackMark } from '../slack/SlackMark';
import { publishSlackView } from '../slack/slackWorkspaces';
import { SettingsCard } from './primitives';
import { settingsRoute } from './routes';
import { useMcpLanes } from './mcpLanes';
import '../css/slack-settings.css';

type SlackAction = 'Sign in' | 'Reconnect' | 'Sign out' | 'Remove' | 'Cancel' | 'Try again' | 'Open Models';

// Twin of SlackServer.MAX_WORKSPACES.
const MAX_WORKSPACES = 5;

export type SlackAccountRow = {
  title: string;
  sub: string;
  tile: 'slack' | 'warn' | 'busy';
  signedIn: boolean;
  /** The first is the row's main action. */
  actions: SlackAction[];
};

/** What a Slack workspace's account row says for the Messages account's sign-in, before anything was checked too. */
export function slackAccountRow(view: SlackViewDto, workspace: SlackWorkspaceDto, lane: McpLaneDto | undefined, checking: boolean): SlackAccountRow {
  const row = (title: string, sub: string, tile: SlackAccountRow['tile'], actions: SlackAction[] = [], signedIn = false) => ({ title, sub, tile, actions, signedIn });
  if (!view.claude) return row('Slack needs a Claude model', `Messages uses ${view.laneLabel}. Slack works with Claude only.`, 'warn', ['Open Models']);
  const found = lane?.servers.find(server => server.serverId === workspace.serverId);
  if (lane?.unavailable != null) return row(`${view.laneLabel} is not ready`, lane.unavailable, 'warn', ['Try again']);
  if (checking || found === undefined) return row('Checking Slack', `With ${view.laneLabel}`, 'busy');
  const profile = workspace.profile;
  const who = profile === null ? null : [profile.name, profile.workspace].filter(part => part !== '').join(' · ');
  switch (found.state) {
    case 'CONNECTED':
      return profile === null
        ? row('Signed in', 'Reading who you are in Slack', 'busy', ['Reconnect', 'Sign out'], true)
        : row(`Signed in as ${profile.name}`, [profile.workspace, `with ${view.laneLabel}`].filter(part => part !== '').join(' · '), 'slack',
          ['Reconnect', 'Sign out'], true);
    case 'SIGN_IN_NEEDED':
      return who === null
        ? row('Not signed in', `Sign in through ${view.laneLabel} to get Slack messages that need you on Home.`, 'slack', ['Sign in', 'Remove'])
        : row('Sign-in expired', who, 'warn', ['Reconnect', 'Sign out']);
    case 'WAITING': return row('Waiting for the browser', 'Finish signing in to Slack on the page that opened.', 'busy', ['Cancel']);
    case 'FAILED': return row('Slack could not be reached', found.detail ?? 'Try again in a moment.', 'warn', ['Try again']);
    case 'UNKNOWN': return row('Not checked yet', `With ${view.laneLabel}`, 'slack', ['Try again']);
  }
}

export default function SlackPage() {
  const [view, setShown] = useState<SlackViewDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [turningOff, setTurningOff] = useState(false);
  const setView = (next: SlackViewDto) => {
    setShown(next);
    publishSlackView(next);
  };
  const serverIds = view === null || !view.claude || view.workspaces.length === 0 ? null : view.workspaces.map(workspace => workspace.serverId);
  const { lanes, error: laneError, act, recheck, isChecking } = useMcpLanes(serverIds, view?.laneId);
  const reading = useRef(new Set<string>());

  useEffect(() => {
    window.bridge.getSlack().then(setView, failure => setError(errorMessage(failure)));
  }, []);

  const lane = lanes?.find(entry => entry.laneId === view?.laneId);
  const unread = view?.workspaces
    .filter(workspace => workspace.profile === null && lane?.servers.find(server => server.serverId === workspace.serverId)?.state === 'CONNECTED')
    .map(workspace => workspace.serverId).join(' ') ?? '';
  // A sign-in that just finished names no one yet; Slack's own profile says who it is.
  useEffect(() => {
    unread.split(' ').filter(id => id !== '' && !reading.current.has(id)).forEach(serverId => {
      reading.current.add(serverId);
      window.bridge.readSlackProfile(serverId).then(setView, failure => setError(errorMessage(failure))).finally(() => { reading.current.delete(serverId); });
    });
  }, [unread]);

  if (view === null) {
    return <div className="setw-page"><h1>Slack</h1>{error !== null && <div className="setw-error" role="alert">{error}</div>}</div>;
  }

  const run = async (action: SlackAction, serverId: string | null) => {
    setError(null);
    if (action === 'Open Models') {
      window.location.hash = settingsRoute('models');
      return;
    }
    if (serverId === null) return;
    setBusy(true);
    try {
      if (action === 'Remove') setView(await window.bridge.removeSlackWorkspace(serverId));
      else if (action === 'Sign out') {
        setView(await window.bridge.signOutSlack(serverId));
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

  // A new Slack workspace starts its sign-in at once; Slack's page asks which workspace.
  const add = async () => {
    setError(null);
    setBusy(true);
    try {
      const next = await window.bridge.addSlackWorkspace();
      setView(next);
      const added = next.workspaces.find(workspace => !view.workspaces.some(known => known.serverId === workspace.serverId));
      if (added !== undefined) await act(added.serverId, next.laneId, 'Sign in');
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setBusy(false);
    }
  };

  const turnOff = async () => {
    setError(null);
    setBusy(true);
    try {
      setView(await window.bridge.turnOffSlack());
      setTurningOff(false);
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setBusy(false);
    }
  };

  const saveGroups = async (serverId: string, groups: string[]) => {
    setError(null);
    try {
      setView(await window.bridge.saveSlackGroups(serverId, groups));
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

      {view.workspaces.length === 0 && (
        <SettingsCard>
          <div className="setw-row">
            <span className="slack-tile"><SlackMark /></span>
            <div className="setw-row-main">
              <div className="setw-row-title">Slack is off</div>
              <div className="setw-row-sub">Add Slack to get messages that mention you and your DMs on Home, and a Slack page in the left column.</div>
            </div>
            <div className="setw-row-controls">
              {view.claude
                ? <Button type="button" size="sm" className="setw-btn" disabled={busy} onClick={() => void add()}>Add Slack</Button>
                : <Button type="button" size="sm" variant="outline" className="setw-btn" onClick={() => void run('Open Models', null)}>Open Models</Button>}
            </div>
          </div>
        </SettingsCard>
      )}

      {view.workspaces.map((workspace, index) => {
        const serverId = workspace.serverId;
        const row = slackAccountRow(view, workspace, lane, isChecking(serverId, view.laneId));
        // Each Slack workspace goes by its own name once there are two.
        const name = view.workspaces.length < 2 ? null : workspace.profile?.workspace || 'New Slack workspace';
        const canAdd = index === 0 && view.claude && view.workspaces.length < MAX_WORKSPACES;
        return (
          <Fragment key={serverId}>
            <div className="setw-section">
              <span className="setw-section-title">{name ?? 'Account'}</span>
              {canAdd && <Button type="button" size="sm" variant="outline" className="setw-btn" disabled={busy} onClick={() => void add()}>Add Slack workspace</Button>}
            </div>
            <SettingsCard>
              <div className="setw-row">
                <span className={`slack-tile${row.tile === 'warn' ? ' is-warn' : ''}`}>
                  {row.tile === 'warn' ? <AlertTriangle size={16} aria-hidden="true" />
                    : row.tile === 'busy' ? <span className="sh-spinner is-spinning"><LoaderCircle size={16} aria-hidden="true" /></span> : <SlackMark />}
                </span>
                <div className="setw-row-main">
                  <div className="setw-row-title">{row.signedIn && row.tile === 'slack' && <Check size={14} className="slack-ok" aria-hidden="true" />}{row.title}</div>
                  <div className="setw-row-sub">{row.sub}</div>
                </div>
                {row.actions.length > 0 && (
                  <div className="setw-row-controls">
                    {row.actions.map((action, index) => (
                      <Button key={action} type="button" size="sm" className="setw-btn" disabled={busy}
                        variant={action === 'Sign out' ? 'ghost' : index === 0 && !row.signedIn ? 'default' : 'outline'} onClick={() => void run(action, serverId)}>
                        {action === 'Sign out' && <LogOut size={14} aria-hidden="true" />}{action}
                      </Button>
                    ))}
                  </div>
                )}
              </div>
            </SettingsCard>

            <div className="setw-section"><span className="setw-section-title">{name === null ? 'Groups that mean me' : `Groups that mean me in ${name}`}</span></div>
            <SettingsCard>
              <div className="setw-row">
                <GroupHandles groups={workspace.groups} onChange={groups => void saveGroups(workspace.serverId, groups)} />
              </div>
            </SettingsCard>
          </Fragment>
        );
      })}
      {view.workspaces.length > 0 && (
        <>
          <p className="setw-footnote">Slack doesn’t tell Shifting which groups you’re in, so type their handles here. A message that mentions one becomes a card.</p>
          <SettingsCard>
            <div className="setw-row">
              <div className="setw-row-main">
                <div className="setw-row-title">Turn off Slack</div>
                <div className="setw-row-sub">Signs out of every Slack workspace and takes Slack out of Shifting, with the messages it kept.</div>
              </div>
              <div className="setw-row-controls">
                <Button type="button" size="sm" variant="outline" className="setw-btn" disabled={busy} onClick={() => setTurningOff(true)}>Turn off</Button>
              </div>
            </div>
          </SettingsCard>
        </>
      )}
      {turningOff && (
        <ConfirmDialog title="Turn off Slack?" confirmLabel="Turn off" destructive busy={busy} onConfirm={() => void turnOff()} onCancel={() => setTurningOff(false)}>
          Shifting signs out of every Slack workspace and forgets its Slack messages and group handles. Slack itself keeps everything.
        </ConfirmDialog>
      )}
    </div>
  );
}

function GroupHandles({ groups, onChange }: { groups: string[]; onChange: (groups: string[]) => void }) {
  const inputId = useId();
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
      <label className="sr-only" htmlFor={inputId}>Add a group handle</label>
      {groups.map(group => (
        <span key={group} className="slack-chip">
          {group}
          <Button type="button" variant="ghost" size="icon-xs" aria-label={`Remove ${group}`} onClick={() => onChange(groups.filter(entry => entry !== group))}>
            <X aria-hidden="true" />
          </Button>
        </span>
      ))}
      <input id={inputId} className="slack-group-input" value={draft} placeholder="Add a group, like @oncall"
        onChange={event => setDraft(event.target.value)} onKeyDown={onKey} onBlur={add} />
    </div>
  );
}
