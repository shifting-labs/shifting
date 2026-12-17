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
import { useContext, useEffect, useState } from 'react';
import { LayerCovered } from '../Zoom';
import { ConfirmDialog } from '../ConfirmDialog';
import { itemStartDefaults } from './taskStartPreferences';
import { itemStartProviders, LaunchFields, launchReady, useLaunchChoice } from './StartDevelopmentDialog';
import { AUTOMATION_STEPS } from './developmentAutomation';
import { errorMessage } from '../errorMessage';
import type { BrowserNotes, ItemStartChoice, ItemStartOptions, DevelopmentAutomationDto, WorkspaceDto } from '../types';
import '../css/start-item.css';

type Props = {
  itemRef: string;
  title: string;
  allowEdit?: boolean;
  browserNotes?: BrowserNotes;
  onCancel: () => void;
  onStart: (choice: ItemStartChoice, send: boolean, workspace: WorkspaceDto) => void;
};

const workspaceName = (space: WorkspaceDto, spaces: WorkspaceDto[]) => {
  const repo = `${space.monitoredOwner}/${space.monitoredRepo}`;
  const name = space.name === repo ? repo : `${space.name} · ${repo}`;
  const ambiguous = spaces.some(other => other.id !== space.id && other.monitoredOwner === space.monitoredOwner && other.monitoredRepo === space.monitoredRepo);
  return ambiguous ? `${name} · ${new URL(space.hostingServer.webBaseUrl).host}` : name;
};

/** The card stays untouched until the user confirms the workspace, agent and source writes together. */
export function StartItemDialog({ itemRef, title, allowEdit = false, browserNotes, onStart, onCancel }: Props) {
  const covered = useContext(LayerCovered);
  const [includeNotes, setIncludeNotes] = useState(true);
  const [options, setOptions] = useState<ItemStartOptions | null>(null);
  const [spaces, setSpaces] = useState<WorkspaceDto[]>([]);
  const [workspaceId, setWorkspaceId] = useState('');
  const [defaultAutomation, setDefaultAutomation] = useState<DevelopmentAutomationDto | null>(null);
  const [draft, setDraft] = useState<ReturnType<typeof itemStartDefaults> | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [reload, setReload] = useState(0);
  const choice = useLaunchChoice(workspaceId, draft?.agent);
  useEffect(() => {
    let active = true;
    setError(null);
    void Promise.all([window.bridge.itemStartOptions(itemRef), window.bridge.listWorkspaces(), window.bridge.getDevelopmentAutomation()])
      .then(([source, workspaces, saved]) => {
        if (!active) return;
        if (workspaces.length === 0) throw new Error('Watch a repository in Workspaces to start a task.');
        if (source.workspaceId !== null && !workspaces.some(space => space.id === source.workspaceId)) {
          throw new Error('This workspace is no longer watched. Refresh the item and try again.');
        }
        setSpaces(workspaces);
        setWorkspaceId(source.workspaceId ?? '');
        setDefaultAutomation(saved);
        setDraft(itemStartDefaults(source.workspaceId ?? '', source, saved));
        setOptions(source);
      }).catch(cause => { if (active) setError(errorMessage(cause)); });
    return () => { active = false; };
  }, [itemRef, reload]);

  const providers = choice.providers && itemStartProviders(choice.providers, workspaceId);
  const rule = draft?.rule ?? null;
  const selected = spaces.find(space => space.id === workspaceId);
  const ready = selected !== undefined && launchReady(providers, choice.laneId, choice.model);
  const jira = options?.kind === 'JIRA';
  const local = options?.kind === 'WORK';
  const confirm = (send: boolean) => {
    if (options === null || draft === null || !ready) return;
    onStart({
      kind: options.kind, workspaceId, ...choice.launch, automation: draft.automation,
      ...(browserNotes && includeNotes ? { browserNotes } : {}),
      itemSettings: {
        sourceId: options.sourceId, revision: options.revision, completionRule: draft.completion, closeRule: local ? null : draft.rule,
        updates: local ? null : { commentOnPublish: draft.publish, commentOnClose: draft.closed },
      },
    }, send, selected);
  };
  const field = 'sh-confirm-dialog__choice';
  const disabled = !ready || options === null || draft === null;
  if (covered) return null;
  return <ConfirmDialog title="Start task" confirmLabel="Start task" confirmDisabled={disabled} onConfirm={() => confirm(true)} onCancel={onCancel}
    extraAction={allowEdit && <Button variant="ghost" size="sm" className="sh-button sh-button--ghost start-item__edit" type="button" disabled={disabled} onClick={() => confirm(false)}>Edit instructions…</Button>}>
    <div className="start-item">
      <div className="start-item__subject">{title}</div>
      {error !== null ? <div role="alert">{error} <Button variant="outline" size="sm" className="sh-button" onClick={() => setReload(value => value + 1)}>Try again</Button></div>
        : options === null || defaultAutomation === null || draft === null ? <span role="status">Loading task settings…</span> : <>
          {options.workspaceId === null ? <label className={field}><span>Workspace</span>
            <select value={workspaceId} onChange={event => {
              const id = event.target.value;
              setWorkspaceId(id);
              setDraft(itemStartDefaults(id, options, defaultAutomation));
            }}>
              <option value="" disabled>Choose a workspace</option>
              {spaces.map(space => <option key={space.id} value={space.id}>{workspaceName(space, spaces)}</option>)}
            </select>
          </label> : <div className="start-item__workspace"><span>Workspace</span><strong>{selected && workspaceName(selected, spaces)}</strong></div>}
          {workspaceId !== '' && <>
            <div className="start-item__fields">
              <LaunchFields {...choice} providers={providers} fieldClassName={field} />
              {providers !== null && !ready && providers.length > 0 && <span role="alert">Choose an available agent and model in this workspace.</span>}
              <label className={field}><span>Automation</span>
                <select value={draft.automation.level} onChange={event => {
                  const step = AUTOMATION_STEPS.find(step => step.level === event.target.value);
                  if (step && step.level !== 'COMMIT') setDraft({ ...draft, automation: { ...draft.automation, level: step.level } });
                }}>
                  {AUTOMATION_STEPS.filter(step => step.level !== 'COMMIT').map(step => <option key={step.level} value={step.level}>{step.title}</option>)}
                </select>
              </label>
              <small>{AUTOMATION_STEPS.find(step => step.level === draft.automation.level)?.description}</small>
            </div>
            {local ? <label className={field}><span>Finish local work</span>
              <select value={draft.completion} onChange={event => setDraft({ ...draft, completion: event.target.value === 'MERGED_DELIVERY' ? 'MERGED_DELIVERY' : 'ACCEPTED_RESULT' })}>
                <option value="MERGED_DELIVERY">When the PR merges</option>
                <option value="ACCEPTED_RESULT">When I accept the result</option>
              </select>
            </label> : <section className="start-item__updates" aria-label="Source updates">
              <strong>{jira ? 'Jira' : 'Issue'} · {options.label}</strong>
              {jira && <small>Starting moves a To Do ticket to In Progress.</small>}
              {browserNotes && <label><input type="checkbox" checked={includeNotes} onChange={event => setIncludeNotes(event.target.checked)} />
                Include the question and answer from Ask as notes</label>}
              <label><input type="checkbox" checked={draft.publish} onChange={event => setDraft({ ...draft, publish: event.target.checked })} />
                {jira ? 'Comment with the PR link and a short status update when published' : 'Comment with the PR link when published'}</label>
              <label><input type="checkbox" checked={draft.closed} onChange={event => setDraft({ ...draft, closed: event.target.checked })} />Comment when the PR merges or closes</label>
              <label className={field}><span>{jira ? 'Move ticket to ' + (rule?.status ?? 'Done') : 'Close issue'}</span>
                <select value={rule?.mode ?? 'OFF'} onChange={event => {
                  const mode = event.target.value;
                  setDraft({ ...draft, rule: mode === 'ASK' || mode === 'AUTO'
                    ? { status: options.closeRule?.status ?? null, comment: false, includeUnmerged: false, ...rule, mode } : null });
                }}>
                  <option value="OFF">Leave open</option><option value="ASK">Ask me first</option><option value="AUTO">Close automatically</option>
                </select>
              </label>
              {rule !== null && <>
                <small>{draft.completion === 'MERGED_DELIVERY' ? 'After a merge, once all linked PRs and tasks finish.' : 'After you accept the result and linked work finishes.'}</small>
                {options.closeRule?.comment && <label><input type="checkbox" checked={rule.comment} onChange={event => setDraft({ ...draft, rule: { ...rule, comment: event.target.checked } })} />
                  Include a summary of linked PRs when closing</label>}
                <label><input type="checkbox" checked={rule.includeUnmerged ?? false} onChange={event => setDraft({ ...draft, rule: { ...rule, includeUnmerged: event.target.checked } })} />
                  Also close if all PRs close without merging</label>
              </>}
            </section>}
          </>}
        </>}
    </div>
  </ConfirmDialog>;
}
