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
import type { McpLaneDto, ModelSettingsDto, SlackAgentDto, SlackWorkspaceDto } from '../types';
import { ConfirmDialog } from '../ConfirmDialog';
import { errorMessage } from '../errorMessage';
import { ProviderIcon, providerBrand } from '../agents/ProviderIcon';
import { modelOptions } from '../settings/ModelsPage';
import { SelectPill, SettingsCard, Toggle } from '../settings/primitives';
import { useMcpLanes } from '../settings/mcpLanes';
import { SlackMark } from './SlackMark';
import { publishSlackView, useSlackView } from './slackWorkspaces';
import '../css/slack-settings.css';
import { WorkspaceFace } from './SlackFace';

type SlackAction = 'Sign in' | 'Reconnect' | 'Sign out' | 'Remove' | 'Cancel' | 'Try again';

// Twin of SlackServer.MAX_WORKSPACES.
const MAX_WORKSPACES = 5;
// The agent picker's value for a workspace that uses the Messages model.
const DEFAULT_AGENT = '__default__';

export type SlackAccountRow = {
  title: string;
  sub: string;
  tile: 'slack' | 'warn' | 'busy';
  signedIn: boolean;
  /** The first is the row's main action. */
  actions: SlackAction[];
};

/** An agent as Settings → Models names it: the model, then the account. */
export function agentName(agent: SlackAgentDto): string {
  return `${agent.modelLabel} · ${agent.label}`;
}

/** Whether an agent account is a Codex one, which reaches Slack through the Slack app connected in the Codex app. */
export function codexLane(laneId: string): boolean {
  return laneId === 'codex' || laneId.startsWith('codex-account-');
}

/** What a Codex workspace's row says: Shifting signs in to nothing, so reading who the user is says whether Codex reaches Slack. */
export function codexAccountRow(workspace: SlackWorkspaceDto, reading: boolean, failure: string | undefined): SlackAccountRow {
  const row = (title: string, sub: string, tile: SlackAccountRow['tile'], actions: SlackAction[], signedIn = false) => ({ title, sub, tile, actions, signedIn });
  const { agent, profile } = workspace;
  if (profile !== null) {
    return row(`Signed in as ${profile.name}`, [profile.workspace, `with ${agent.label} · Slack app in Codex`].filter(part => part !== '').join(' · '), 'slack', ['Remove'], true);
  }
  if (reading || failure === undefined) return row('Connecting', `Reading Slack with ${agent.label}`, 'busy', []);
  return row('Slack is not connected in Codex', `Connect Slack in the Codex app's Apps, then try again. ${failure}`, 'warn', ['Try again', 'Remove']);
}

/** What a Slack workspace's account row says for its agent's sign-in, before anything was checked too. */
export function slackAccountRow(workspace: SlackWorkspaceDto, lane: McpLaneDto | undefined, checking: boolean): SlackAccountRow {
  const row = (title: string, sub: string, tile: SlackAccountRow['tile'], actions: SlackAction[] = [], signedIn = false) => ({ title, sub, tile, actions, signedIn });
  const agent = workspace.agent;
  if (!agent.claude) return row('Slack needs a Claude account', `${agent.label} can't sign in to Slack. Choose a Claude account below.`, 'warn', ['Remove']);
  const found = lane?.servers.find(server => server.serverId === workspace.serverId);
  if (lane?.unavailable != null) return row(`${agent.label} is not ready`, lane.unavailable, 'warn', ['Try again']);
  if (checking || found === undefined) return row('Checking Slack', `With ${agent.label}`, 'busy');
  const profile = workspace.profile;
  const who = profile === null ? null : [profile.name, profile.workspace].filter(part => part !== '').join(' · ');
  switch (found.state) {
    case 'CONNECTED':
      return profile === null
        ? row('Signed in', 'Reading who you are in Slack', 'busy', ['Reconnect', 'Sign out'], true)
        : row(`Signed in as ${profile.name}`, [profile.workspace, `with ${agent.label}`].filter(part => part !== '').join(' · '), 'slack',
          ['Reconnect', 'Sign out'], true);
    case 'SIGN_IN_NEEDED':
      return who === null
        ? row('Not signed in', `Sign in through ${agent.label} to get Slack messages that need you on Home.`, 'slack', ['Sign in', 'Remove'])
        : row('Sign-in expired', who, 'warn', ['Reconnect', 'Sign out']);
    case 'WAITING': return row('Waiting for the browser', 'Finish signing in to Slack on the page that opened.', 'busy', ['Cancel']);
    case 'FAILED': return row('Slack could not be reached', found.detail ?? 'Try again in a moment.', 'warn', ['Try again']);
    case 'UNKNOWN': return row('Not checked yet', `With ${agent.label}`, 'slack', ['Try again']);
  }
}

/**
 * Show Slack, then every Slack workspace the user added, each with its sign-in, its agent, its on/off switch and its group handles, plus Add
 * and Remove.
 * Settings → Slack and the Slack page's connections dialog both show this.
 */
export function SlackConnections({ onOpenModels }: { onOpenModels: () => void }) {
  const view = useSlackView();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [models, setModels] = useState<ModelSettingsDto | null>(null);
  const { lanes, error: laneError, act, recheck, isChecking } = useMcpLanes(null);
  const checked = useRef(new Set<string>());
  const reading = useRef(new Set<string>());
  // A Codex workspace's last failed read, by workspace: it shows on the row rather than over the page.
  const [codexFailures, setCodexFailures] = useState<Record<string, string>>({});
  const [codexReading, setCodexReading] = useState<string[]>([]);

  useEffect(() => {
    window.bridge.getSlack().then(publishSlackView, failure => setError(errorMessage(failure)));
    window.bridge.getModelSettings().then(setModels, () => {});
  }, []);

  // Each workspace's sign-in is its own agent's: check each pair once, as it first appears.
  const pairs = view?.workspaces.filter(workspace => workspace.agent.claude).map(workspace => `${workspace.serverId} ${workspace.agent.laneId}`).join(',') ?? '';
  useEffect(() => {
    pairs.split(',').filter(pair => pair !== '' && !checked.current.has(pair)).forEach(pair => {
      checked.current.add(pair);
      const [serverId, laneId] = pair.split(' ');
      void recheck([serverId], laneId);
    });
  }, [pairs, recheck]);

  const laneOf = (workspace: SlackWorkspaceDto) => lanes?.find(entry => entry.laneId === workspace.agent.laneId);
  const unread = view?.workspaces
    .filter(workspace => workspace.profile === null && (workspace.codex
      ? codexFailures[workspace.serverId] === undefined
      : laneOf(workspace)?.servers.find(server => server.serverId === workspace.serverId)?.state === 'CONNECTED'))
    .map(workspace => workspace.serverId).join(' ') ?? '';
  const codexIds = view?.workspaces.filter(workspace => workspace.codex).map(workspace => workspace.serverId) ?? [];
  // A sign-in that just finished names no one yet; Slack's own profile says who it is.
  useEffect(() => {
    unread.split(' ').filter(id => id !== '' && !reading.current.has(id)).forEach(serverId => {
      reading.current.add(serverId);
      readProfile(serverId);
    });
    // readProfile only reads the bridge and sets state, so the ids that need it are the effect's whole input.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [unread]);

  function readProfile(serverId: string) {
    const codex = codexIds.includes(serverId);
    if (codex) setCodexReading(ids => [...ids, serverId]);
    window.bridge.readSlackProfile(serverId).then(next => {
      publishSlackView(next);
      if (codex) setCodexFailures(({ [serverId]: _, ...rest }) => rest);
    }, failure => {
      if (codex) setCodexFailures(failures => ({ ...failures, [serverId]: errorMessage(failure) }));
      else setError(errorMessage(failure));
    }).finally(() => {
      reading.current.delete(serverId);
      if (codex) setCodexReading(ids => ids.filter(id => id !== serverId));
    });
  }

  if (view === null) return error === null ? null : <div className="setw-error" role="alert">{error}</div>;

  const step = async (work: () => Promise<void>) => {
    setError(null);
    setBusy(true);
    try {
      await work();
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setBusy(false);
    }
  };

  const run = (action: SlackAction, workspace: SlackWorkspaceDto) => step(async () => {
    const { serverId, agent } = workspace;
    if (action === 'Remove') publishSlackView(await window.bridge.removeSlackWorkspace(serverId));
    else if (workspace.codex) {
      reading.current.add(serverId);
      readProfile(serverId);
    }
    else if (action === 'Sign out') {
      publishSlackView(await window.bridge.signOutSlack(serverId));
      await recheck([serverId], agent.laneId);
    }
    else if (action === 'Try again') await recheck([serverId], agent.laneId);
    else await act(serverId, agent.laneId, action === 'Cancel' ? 'Cancel' : 'Sign in');
  });

  // A new Slack workspace starts its sign-in at once; Slack's page asks which workspace.
  const add = () => step(async () => {
    const next = await window.bridge.addSlackWorkspace();
    publishSlackView(next);
    const added = next.workspaces.find(workspace => !view.workspaces.some(known => known.serverId === workspace.serverId));
    if (added !== undefined && added.agent.claude) await act(added.serverId, added.agent.laneId, 'Sign in');
  });

  const addCodex = (value: string) => step(async () => {
    const separator = value.indexOf('::');
    publishSlackView(await window.bridge.addSlackCodexWorkspace({ configId: value.slice(0, separator), model: value.slice(separator + 2) }));
  });

  const choose = (workspace: SlackWorkspaceDto, value: string) => step(async () => {
    const separator = value.indexOf('::');
    const next = await window.bridge.chooseSlackAgent(workspace.serverId,
      value === DEFAULT_AGENT ? null : { configId: value.slice(0, separator), model: value.slice(separator + 2) });
    publishSlackView(next);
    if (workspace.codex) setCodexFailures(({ [workspace.serverId]: _, ...rest }) => rest);
    const chosen = next.workspaces.find(entry => entry.serverId === workspace.serverId);
    if (chosen !== undefined && chosen.agent.claude) await recheck([chosen.serverId], chosen.agent.laneId);
  });

  const turn = (workspace: SlackWorkspaceDto, on: boolean) => step(async () => {
    publishSlackView(await window.bridge.turnSlackWorkspace(workspace.serverId, on));
  });

  const saveGroups = (workspace: SlackWorkspaceDto, groups: string[]) => step(async () => {
    publishSlackView(await window.bridge.saveSlackGroups(workspace.serverId, groups));
  });

  const removeAll = () => step(async () => {
    publishSlackView(await window.bridge.removeSlack());
    setRemoving(false);
  });

  const show = (shown: boolean) => step(async () => {
    publishSlackView(await window.bridge.showSlack(shown));
  });

  // A Claude account signs in to Slack here; a Codex account reaches the Slack app connected in the Codex app, one workspace each.
  const laneOfOption = (value: string) => value.slice(0, value.indexOf('::'));
  const claudeOptions = models === null ? [] : modelOptions(models).filter(option => providerBrand(laneOfOption(option.value)) === 'claude');
  const codexOptions = models === null ? [] : modelOptions(models).filter(option => codexLane(laneOfOption(option.value)));
  const codexTaken = (except: string | null) => new Set(view.workspaces.filter(workspace => workspace.codex && workspace.serverId !== except).map(workspace => workspace.agent.laneId));
  const freeCodex = codexOptions.filter(option => !codexTaken(null).has(laneOfOption(option.value)));
  // The Messages model's Codex account first, when it is one.
  const nextCodex = freeCodex.find(option => laneOfOption(option.value) === view.laneId) ?? freeCodex[0];
  const canAddCodex = nextCodex !== undefined && view.workspaces.length < MAX_WORKSPACES;
  const problem = error ?? laneError;
  return (
    <>
      {problem !== null && <div className="setw-error" role="alert">{problem}</div>}

      {view.workspaces.length > 0 && (
        <SettingsCard>
          <div className="setw-row">
            <span className="slack-tile"><SlackMark /></span>
            <div className="setw-row-main">
              <div className="setw-row-title">Show Slack</div>
              <div className="setw-row-sub">{view.shown
                ? 'Slack is in the left column and on Home, and checks run.'
                : 'Hidden: no checks run and Slack shows only here. You stay signed in, so showing it again needs no sign-in.'}</div>
            </div>
            <div className="setw-row-controls">
              <Toggle on={view.shown} label="Show Slack" disabled={busy} onChange={on => void show(on)} />
            </div>
          </div>
        </SettingsCard>
      )}

      {view.workspaces.length === 0 && (
        <SettingsCard>
          <div className="setw-row">
            <span className="slack-tile"><SlackMark /></span>
            <div className="setw-row-main">
              <div className="setw-row-title">Slack is not added</div>
              <div className="setw-row-sub">{view.claude || canAddCodex
                ? 'Add Slack to get messages that mention you and your DMs on Home, and a Slack page in the left column.'
                : `Messages uses ${view.laneLabel}. Slack works with Claude or Codex accounts, so choose one for Messages first.`}</div>
            </div>
            <div className="setw-row-controls">
              {view.claude && <Button type="button" size="sm" className="setw-btn" disabled={busy} onClick={() => void add()}>Add Slack</Button>}
              {canAddCodex && <Button type="button" size="sm" variant={view.claude ? 'outline' : 'default'} className="setw-btn" disabled={busy}
                onClick={() => void addCodex(nextCodex.value)}>Add with Codex</Button>}
              {!view.claude && !canAddCodex && <Button type="button" size="sm" variant="outline" className="setw-btn" onClick={onOpenModels}>Open Models</Button>}
            </div>
          </div>
        </SettingsCard>
      )}

      {view.workspaces.map((workspace, index) => {
        const row = workspace.codex
          ? codexAccountRow(workspace, codexReading.includes(workspace.serverId), codexFailures[workspace.serverId])
          : slackAccountRow(workspace, laneOf(workspace), isChecking(workspace.serverId, workspace.agent.laneId));
        // Each Slack workspace goes by its own name once there are two.
        const name = view.workspaces.length < 2 ? 'Account' : workspace.profile?.workspace || 'New Slack workspace';
        const canAdd = index === 0 && view.claude && view.workspaces.length < MAX_WORKSPACES;
        const agentValue = workspace.agent.explicit ? `${workspace.agent.laneId}::${workspace.agent.model}` : DEFAULT_AGENT;
        return (
          <Fragment key={workspace.serverId}>
            <div className="setw-section">
              <span className="setw-section-title">{name}</span>
              {canAdd && <Button type="button" size="sm" variant="outline" className="setw-btn" disabled={busy} onClick={() => void add()}>Add Slack workspace</Button>}
              {index === 0 && canAddCodex && <Button type="button" size="sm" variant="outline" className="setw-btn" disabled={busy}
                onClick={() => void addCodex(nextCodex.value)}>Add with Codex</Button>}
            </div>
            <SettingsCard>
              <div className="setw-row">
                <span className={`slack-tile${row.tile === 'warn' ? ' is-warn' : ''}`}>
                  {row.tile === 'warn' ? <AlertTriangle size={16} aria-hidden="true" />
                    : row.tile === 'busy' ? <span className="sh-spinner is-spinning"><LoaderCircle size={16} aria-hidden="true" /></span>
                      : workspace.profile?.workspace ? <WorkspaceFace name={workspace.profile.workspace} /> : <SlackMark />}
                </span>
                <div className="setw-row-main">
                  <div className="setw-row-title">{row.signedIn && row.tile === 'slack' && <Check size={14} className="slack-ok" aria-hidden="true" />}{row.title}</div>
                  <div className="setw-row-sub">{workspace.on ? row.sub : `Off · ${row.sub}`}</div>
                </div>
                <div className="setw-row-controls">
                  {row.actions.map((action, actionIndex) => (
                    <Button key={action} type="button" size="sm" className="setw-btn" disabled={busy}
                      variant={action === 'Sign out' || action === 'Remove' ? 'ghost' : actionIndex === 0 && !row.signedIn ? 'default' : 'outline'}
                      onClick={() => void run(action, workspace)}>
                      {action === 'Sign out' && <LogOut size={14} aria-hidden="true" />}{action}
                    </Button>
                  ))}
                  <Toggle on={workspace.on} label={`Check ${name === 'Account' ? 'Slack' : name} for messages`} disabled={busy} onChange={on => void turn(workspace, on)} />
                </div>
              </div>
              <div className="setw-row">
                <div className="setw-row-main">
                  <div className="setw-row-title">Agent</div>
                  <div className="setw-row-sub">{workspace.codex ? 'Checks this workspace and sends your replies through its Slack app' : 'Signs in to this workspace, checks it, and sends your replies'}</div>
                </div>
                <div className="setw-row-controls">
                  <SelectPill wide ariaLabel={`Agent for ${name === 'Account' ? 'Slack' : name}`} value={agentValue} disabled={busy}
                    label={workspace.agent.explicit ? agentName(workspace.agent) : `Default · ${agentName(workspace.agent)}`}
                    icon={<ProviderIcon id={workspace.agent.laneId} />}
                    options={workspace.codex
                      ? codexOptions.filter(option => !codexTaken(workspace.serverId).has(laneOfOption(option.value)))
                      : [{ value: DEFAULT_AGENT, label: 'Default', note: 'Messages in Settings → Models' }, ...claudeOptions]}
                    onSelect={value => void choose(workspace, value)} />
                </div>
              </div>
              <div className="setw-row">
                <div className="setw-row-main">
                  <div className="setw-row-title">Groups that mean me</div>
                  <div className="setw-row-sub">Their mentions land with yours. Slack doesn’t say which groups you’re in.</div>
                </div>
              </div>
              <div className="setw-row">
                <GroupHandles groups={workspace.groups} onChange={groups => void saveGroups(workspace, groups)} />
              </div>
            </SettingsCard>
          </Fragment>
        );
      })}

      {view.workspaces.length > 0 && (
        <>
          <p className="setw-footnote">Checks only fetch messages, so they always run at the agent’s lowest effort. Polish and replies use each agent as you set it.</p>
          <SettingsCard>
            <div className="setw-row">
              <div className="setw-row-main">
                <div className="setw-row-title">Remove Slack</div>
                <div className="setw-row-sub">Signs out of every Slack workspace and forgets what Shifting kept from Slack. To pause Slack instead, switch off Show Slack.</div>
              </div>
              <div className="setw-row-controls">
                <Button type="button" size="sm" variant="outline" className="setw-btn" disabled={busy} onClick={() => setRemoving(true)}>Remove</Button>
              </div>
            </div>
          </SettingsCard>
        </>
      )}
      {removing && (
        <ConfirmDialog title="Remove Slack?" confirmLabel="Remove" destructive busy={busy} onConfirm={() => void removeAll()} onCancel={() => setRemoving(false)}>
          Shifting signs out of every Slack workspace and forgets its Slack messages and group handles. Slack itself keeps everything.
        </ConfirmDialog>
      )}
    </>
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
