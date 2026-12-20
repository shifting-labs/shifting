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
import { useEffect, useState } from 'react';
import { AUTOMATION_STEPS } from '../agents/developmentAutomation';
import { itemStartProviders, LaunchFields, launchReady, useLaunchChoice } from '../agents/StartDevelopmentDialog';
import { lastTaskStart, rememberTaskStart, type PreferredAgent } from '../agents/taskStartPreferences';
import { ConfirmDialog } from '../ConfirmDialog';
import { errorMessage } from '../errorMessage';
import type { DevelopmentAutomationDto } from '../types';
import '../css/start-item.css';

/** How a pull request's task starts. Only development on the user's own pull request goes further by itself. */
export type PullTaskLaunch = { laneId: string; model: string; effort: string | null; level?: DevelopmentAutomationDto['level'] };

/** Asks which agent takes a pull request's new task, with the last choices filled in, before anything starts. */
export default function StartPullTaskDialog({ kind, workspaceId, repo, title, number, authored, onStart, onCancel }: {
  kind: 'development' | 'review';
  workspaceId: string;
  repo: string;
  title: string;
  number: number;
  /** Whether the pull request is the user's own. */
  authored: boolean;
  onStart: (launch: PullTaskLaunch) => Promise<void>;
  onCancel: () => void;
}): React.JSX.Element {
  const [defaults, setDefaults] = useState<{ agent?: PreferredAgent; automation: DevelopmentAutomationDto | null } | null>(null);
  const [level, setLevel] = useState<DevelopmentAutomationDto['level']>('DRAFT_PR');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const review = kind === 'review';
  useEffect(() => {
    let live = true;
    void (async () => {
      if (review) {
        const agent = (await window.bridge.getModelSettings()).agents.find(candidate => candidate.type === 'REVIEW');
        return { agent: agent && { laneId: agent.configId, model: agent.model, effort: agent.effort || null }, automation: null };
      }
      return { agent: lastTaskStart(workspaceId)?.agent, automation: await window.bridge.getDevelopmentAutomation() };
    })().then(read => {
      if (!live) return;
      setDefaults(read);
      if (read.automation !== null) setLevel(lastTaskStart(workspaceId)?.level ?? read.automation.level);
    }, failure => { if (live) setError(errorMessage(failure)); });
    return () => { live = false; };
  }, [review, workspaceId]);
  const choice = useLaunchChoice(defaults === null ? '' : workspaceId, defaults?.agent);
  const providers = choice.providers && itemStartProviders(choice.providers, workspaceId);
  const ready = launchReady(providers, choice.laneId, choice.model);
  const automates = !review && authored;
  const start = async () => {
    setBusy(true);
    setError(null);
    try {
      await onStart({ ...choice.launch, ...automates ? { level } : {} });
      if (automates && defaults?.automation) rememberTaskStart({ workspaceId, ...choice.launch, automation: { ...defaults.automation, level } });
    }
    catch (failure) { setError(errorMessage(failure)); setBusy(false); }
  };
  const label = review ? 'Start a review' : 'Start development';
  const field = 'sh-confirm-dialog__choice';
  return <ConfirmDialog title={label} confirmLabel={busy ? 'Starting…' : label} busy={busy} confirmDisabled={!ready} onConfirm={() => { void start(); }} onCancel={onCancel}>
    <div className="start-item">
      <div className="start-item__subject">{title} <span className="start-item__number">#{number}</span></div>
      <div className="start-item__workspace"><span>Workspace</span><strong>{repo}</strong></div>
      <div className="start-item__fields">
        {defaults !== null && <LaunchFields {...choice} providers={providers} fieldClassName={field} />}
        {providers !== null && providers.length > 0 && !ready && <span role="alert">Choose an available agent and model in this workspace.</span>}
        {automates && <><label className={field}><span>Automation</span>
          <select value={level} onChange={event => setLevel(AUTOMATION_STEPS.find(step => step.level === event.target.value)?.level ?? level)}>
            {AUTOMATION_STEPS.map(step => <option key={step.level} value={step.level}>{step.title}</option>)}
          </select>
        </label>
        <small>{AUTOMATION_STEPS.find(step => step.level === level)?.description}</small></>}
        {review && <small className="start-item__says">Reads the change and leaves its comments for you to check. Nothing is posted until you send it.</small>}
        {!review && !authored && <small className="start-item__says">This is someone else’s pull request. The agent works on its own local branch, and nothing is pushed unless you ask.</small>}
      </div>
      {error !== null && <div role="alert">{error}</div>}
    </div>
  </ConfirmDialog>;
}
