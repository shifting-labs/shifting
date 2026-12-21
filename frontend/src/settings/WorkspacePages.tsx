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
import { useState } from 'react';
import { clock } from '@shifting/ui/displayText';
import type {
  AgentModelType,
  ModelSettingsDto,
  WorkspaceDto,
  WorkspaceSettingsDto,
} from '../types';
import RepoAvatar from '../RepoAvatar';
import { providerName } from '../pulls/PullRequestWorkspace';
import { RelatedWorkspaceSettings } from '../workspaces/RelatedWorkspaces';
import { isAntigravityAccount, isClaudeLane, isCodexAccount, isDeepSeekKeyLane } from './model';
import ProviderRow, { ProvidersHeading } from './ProviderRow';
import CliAccountsCard, { type CliAccountActions } from './CliAccountsCard';
import { AgentModelControls, typeLabel, type ModelChoice } from './ModelsPage';
import { Badge, SettingsCard, SettingsRow, Toggle } from './primitives';

/** Every workspace page says under its title which workspace it edits, because the picker can point anywhere. */
function WorkspaceLine({ workspace }: { workspace: WorkspaceDto }) {
  return (
    <div className="setw-workspace-line">
      <RepoAvatar github={workspace.hostingServer.provider !== 'GITLAB'} owner={workspace.selectedOwner} repo={workspace.selectedRepo} size={17} radius={4} />
      <span>{workspace.selectedOwner}/{workspace.selectedRepo}</span>
    </div>
  );
}

export function WorkspaceRepositoryPage({ workspace, settings, error, onUnlinkUpstream, onSaveTarget, onResetTarget, onRename }: {
  workspace: WorkspaceDto;
  settings: WorkspaceSettingsDto | null;
  error: string | null;
  onUnlinkUpstream: () => void;
  onSaveTarget: (branch: string) => void;
  onResetTarget: () => void;
  onRename: (name: string) => void;
}) {
  const [branch, setBranch] = useState<string | null>(null);
  const [workspaceName, setWorkspaceName] = useState<string | null>(null);
  const target = settings?.commitsTarget ?? null;
  const branchValue = branch ?? target?.branch ?? '';
  const nameValue = workspaceName ?? workspace.name;

  const commitName = () => {
    const trimmed = nameValue.trim();
    setWorkspaceName(null);
    if (trimmed !== '' && trimmed !== workspace.name) onRename(trimmed);
  };

  return (
    <div className="setw-page">
      <h1>Repository</h1>
      <WorkspaceLine workspace={workspace} />
      {error !== null && <div className="setw-error" role="alert">{error}</div>}

      <SettingsCard>
        <SettingsRow title="Name">
          <input
            className="setw-input"
            aria-label="Workspace name"
            style={{ width: 220 }}
            value={nameValue}
            onChange={event => setWorkspaceName(event.target.value)}
            onBlur={commitName}
            onKeyDown={event => { if (event.key === 'Enter') event.currentTarget.blur(); }}
          />
        </SettingsRow>
        <div className="setw-row">
          <div className="setw-row-label">Local checkout</div>
          {/* A managed path is long and unwrappable, so it gets the read-only field the tokens use. */}
          <div className="setw-token setw-mono is-wrap">{workspace.localRepositoryPath}</div>
        </div>
        {workspace.upstreamRepositoryId !== null && (
          <SettingsRow title="Linked upstream" badge={<Badge>PRs open here</Badge>}
            subtitle={<span className="setw-mono">{workspace.upstreamOwner}/{workspace.upstreamRepo}</span>}>
            <Button variant="ghost" type="button" className="setw-btn is-quiet" onClick={onUnlinkUpstream}>Unlink</Button>
          </SettingsRow>
        )}
      </SettingsCard>

      {workspace.capabilities?.forkWorkflows !== false && <RelatedWorkspaceSettings key={workspace.id} workspace={workspace} />}

      <div className="setw-section"><span className="setw-section-title">Commits</span></div>
      <SettingsCard>
        <SettingsRow
          title="Default target branch"
          badge={target?.overridden === false ? <Badge>automatic</Badge> : undefined}
          subtitle={target === null ? undefined : (target.overridden
            ? 'Cherry-picks and commits land here'
            : `Following this repository's default branch on ${target.remote}`)}
        >
          {/* The remote is not editable — it is upstream when one is linked and origin
              otherwise — so it reads as the fixed half of one field rather than a second value. */}
          <span className="setw-branch">
            <span className="setw-mono">{target === null ? '' : `${target.remote}/`}</span>
            <input
              className="setw-mono"
              aria-label="Default target branch"
              value={branchValue}
              onChange={event => setBranch(event.target.value)}
            />
          </span>
          <Button
            type="button"
            className="setw-btn-primary"
            disabled={branchValue.trim() === '' || branchValue === target?.branch}
            onClick={() => { onSaveTarget(branchValue.trim()); setBranch(null); }}
          >
            Save
          </Button>
          {target?.overridden === true && (
            <button
              type="button"
              className="setw-link"
              onClick={() => { setBranch(null); onResetTarget(); }}
            >
              Use automatic
            </button>
          )}
        </SettingsRow>
      </SettingsCard>
    </div>
  );
}

export function WorkspaceAgentsPage({
  workspace, settings, models, checking, saving = false, error, onChoose, onUseGlobal, onCheck, onSignIn, accountActions,
  onAddAntigravityAccount, onRemoveAntigravityAccount, onRestrictAntigravityAccount, onSetReviewer, onSaveSignIn, onRunSignIn,
}: {
  workspace: WorkspaceDto;
  settings: WorkspaceSettingsDto | null;
  models: ModelSettingsDto | null;
  checking: boolean;
  saving?: boolean;
  error: string | null;
  onChoose: (type: AgentModelType, choice: ModelChoice) => void;
  onUseGlobal: (type: AgentModelType) => void;
  onCheck: () => void;
  /** Opens that lane's sign-in terminal; this is where a blocked composer sends the user. */
  onSignIn?: (providerId: string) => void;
  accountActions?: CliAccountActions;
  onAddAntigravityAccount?: (label: string) => Promise<void>;
  onRemoveAntigravityAccount?: (laneId: string) => Promise<void>;
  onRestrictAntigravityAccount?: (laneId: string) => Promise<void>;
  onSetReviewer?: (on: boolean) => void;
  onSaveSignIn?: (command: string, hours: number) => void;
  onRunSignIn?: () => Promise<void>;
}) {
  const providers = (models?.providers ?? []).filter(provider => !isClaudeLane(provider.id) && !isCodexAccount(provider.id) && !isAntigravityAccount(provider.id));
  return (
    <div className="setw-page">
      <h1>Model overrides</h1>
      <WorkspaceLine workspace={workspace} />
      {error !== null && <div className="setw-error" role="alert">{error}</div>}

      <SettingsCard>
        {settings === null || models === null
          ? <div className="setw-row-empty">Loading models…</div>
          : settings.agents.map(agent => (
            <SettingsRow key={agent.type} title={typeLabel(agent.type)}
              subtitle={`${agent.explicit ? 'For this repository' : 'Global default'} · ${agent.label}`}>
              <AgentModelControls agent={agent} settings={models} saving={saving} onChoose={choice => onChoose(agent.type, choice)} />
              {agent.explicit && <button type="button" className="setw-link" onClick={() => onUseGlobal(agent.type)}>Use global</button>}
            </SettingsRow>
          ))}
      </SettingsCard>

      <div className="setw-footnote">Overrides apply to new tasks in this workspace. Existing tasks keep their original account.</div>
      <div className="setw-section"><span className="setw-section-title">Workflow</span></div>
      <SettingsCard>
        {settings === null
          ? <div className="setw-row-empty">Loading workflow…</div>
          : (
            <>
              <SettingsRow title="Reviewer" subtitle="Reviews each task once before it publishes using the Review model.">
                <Toggle on={settings.reviewer} label="Review each task once before it publishes" disabled={onSetReviewer === undefined}
                  onChange={on => onSetReviewer?.(on)} />
              </SettingsRow>
              {/* Keyed by the saved command, so a save that lands clears what was typed. */}
              <SignInRow key={settings.signIn?.command ?? ''} setting={settings.signIn} onSave={onSaveSignIn} onRun={onRunSignIn} />
            </>
          )}
      </SettingsCard>
      <ProvidersHeading checkedAt={models?.checkedAt} checking={checking} onCheck={onCheck} />
      <SettingsCard>
        {providers.length === 0 && <div className="setw-row-empty">{checking || models === null ? 'Checking providers…' : 'No other providers found.'}</div>}
        {providers.map(provider => (
          <ProviderRow key={provider.id} provider={provider} checking={checking}
            onCheck={onCheck} onSignIn={isDeepSeekKeyLane(provider.id) ? undefined : onSignIn} />
        ))}
      </SettingsCard>
      {(accountActions || onAddAntigravityAccount) && <div className="setw-footnote">
        Accounts added here work only in this repository. Global accounts remain available.
        Select new accounts for Development and Review in Model overrides.
      </div>}
      <CliAccountsCard providerName="Codex" providers={models?.providers ?? []} checking={checking} onCheck={onCheck}
        onSignIn={onSignIn} repository {...accountActions?.('Codex')} />
      <CliAccountsCard providers={models?.providers ?? []} checking={checking} onCheck={onCheck}
        onSignIn={onSignIn} repository {...accountActions?.('Claude')} />
      <CliAccountsCard providerName="Antigravity" providers={models?.providers ?? []} checking={checking} onCheck={onCheck} onSignIn={onSignIn}
        onAddProfile={onAddAntigravityAccount} onRemove={onRemoveAntigravityAccount} repository onRestrict={onRestrictAntigravityAccount} />
    </div>
  );
}

const DEFAULT_SIGN_IN_HOURS = 12;

/**
 * The command a turn runs first, outside the agent, when this repository's last sign-in is too old: a company package
 * server's daily browser login, for example.
 */
function SignInRow({ setting, onSave, onRun }: {
  setting: WorkspaceSettingsDto['signIn'];
  onSave?: (command: string, hours: number) => void;
  onRun?: () => Promise<void>;
}) {
  const [command, setCommand] = useState<string | null>(null);
  const [hours, setHours] = useState<string | null>(null);
  const [running, setRunning] = useState(false);
  const commandValue = command ?? setting?.command ?? '';
  const hoursValue = hours ?? String(setting?.hours ?? DEFAULT_SIGN_IN_HOURS);
  const parsedHours = Number(hoursValue);
  const validHours = Number.isInteger(parsedHours) && parsedHours >= 1 && parsedHours <= 720;
  const changed = commandValue.trim() !== (setting?.command ?? '') || (setting !== null && parsedHours !== setting.hours);
  const subtitle = setting === null
    ? 'Runs in your login shell before an agent starts, when the last sign-in is older than this'
    : setting.signedInAt === null ? 'Not signed in yet' : `Last signed in ${clock(new Date(setting.signedInAt))}`;
  return (
    <SettingsRow title="Sign in before work" subtitle={subtitle}>
      <input
        className="setw-input setw-mono"
        aria-label="Sign-in command"
        placeholder="./scripts/login.sh"
        style={{ width: 220 }}
        value={commandValue}
        onChange={event => setCommand(event.target.value)}
      />
      <input
        className="setw-input"
        type="number"
        min={1}
        max={720}
        aria-label="Sign in again after this many hours"
        style={{ width: 56 }}
        value={hoursValue}
        onChange={event => setHours(event.target.value)}
      />
      <span className="setw-row-sub">hours</span>
      <Button type="button" className="setw-btn-primary" disabled={onSave === undefined || !changed || !validHours}
        onClick={() => onSave?.(commandValue.trim(), parsedHours)}>
        Save
      </Button>
      {setting !== null && onRun !== undefined && (
        <Button variant="ghost" type="button" className="setw-btn is-quiet" disabled={running || changed}
          onClick={() => { setRunning(true); void onRun().finally(() => setRunning(false)); }}>
          {running ? 'Signing in…' : 'Run now'}
        </Button>
      )}
    </SettingsRow>
  );
}

export function WorkspaceAdvancedPage({ workspace, busy, error, onUnwatch, onDelete }: {
  workspace: WorkspaceDto;
  busy: boolean;
  error: string | null;
  onUnwatch: () => void;
  onDelete: () => void;
}) {
  return (
    <div className="setw-page">
      <h1>Advanced</h1>
      <WorkspaceLine workspace={workspace} />
      {error !== null && <div className="setw-error" role="alert">{error}</div>}
      <SettingsCard>
        <SettingsRow title="Unwatch workspace" subtitle="Moves it to Retired and keeps local data">
          <Button variant="outline" type="button" className="setw-btn" disabled={busy} onClick={onUnwatch}>
            {busy ? 'Unwatching…' : 'Unwatch'}
          </Button>
        </SettingsRow>
        <SettingsRow title="Delete local data" subtitle={`Keeps everything on ${providerName(workspace.hostingServer)}`}>
          <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={busy} onClick={onDelete}>Delete…</Button>
        </SettingsRow>
      </SettingsCard>
    </div>
  );
}
