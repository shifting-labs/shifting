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
import { Bot } from 'lucide-react';
import { useRef, useState, type ReactNode } from 'react';
import { LaunchFields, launchReady, useLaunchChoice } from '../agents/StartDevelopmentDialog';
import { conflictFixPrompt, requestTaskFix } from '../agents/taskFix';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import type { PullRequestTaskLink } from '../types';

/** Where a fix goes: the pull request's developer task, or a new one when the pull request is your own. */
export type ConflictFixTarget = {
  workspaceId: string;
  developerTask: PullRequestTaskLink | null;
  authored: boolean;
};

/**
 * Asks the developer agent for a fix. An existing developer task gets the request in one click, queued behind a running turn; without
 * one, `choice` unfolds a provider, model and effort choice and starts the task on it.
 */
export function useTaskFix({ target, repo, number, label, message, keyPrefix }: {
  /** Null while nothing can take the request, such as before its task is known; then there is no button. */
  target: ConflictFixTarget | null;
  repo: string;
  number: number;
  label: string;
  message: () => string;
  /** Tells the backend the request is the user's own words, so it authorizes the task's usual delivery. */
  keyPrefix: string;
}): { button: ReactNode; said: ReactNode; choice: ReactNode; error: ReactNode } {
  const [started, setStarted] = useState<PullRequestTaskLink | null>(null);
  const [choosing, setChoosing] = useState(false);
  const [sending, setSending] = useState(false);
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const keys = useRef(new Map<string, string>());
  if (target === null) return { button: null, said: null, choice: null, error: null };
  const task = started ?? target.developerTask;
  const disabled = task === null && !target.authored ? 'Only for your own pull requests' : null;

  const fix = async (launch?: { laneId: string; model: string; effort: string | null }) => {
    setSending(true);
    setError(null);
    try {
      const link = task ?? await window.bridge.assignPullRequestAgent(target.workspaceId, repo, number, false, launch);
      setStarted(link);
      await requestTaskFix(window.bridge, keys.current, `${repo}#${number}`, link.taskId, link.workspaceId, message(), keyPrefix);
      setSent(true);
      setChoosing(false);
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setSending(false);
    }
  };

  return {
    button: <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={disabled !== null || sending || choosing}
      title={disabled ?? (task === null ? 'Choose the agent that starts this pull request’s developer task' : 'Send the request to the developer task')}
      aria-expanded={task === null && disabled === null ? choosing : undefined}
      onClick={() => { if (task === null) setChoosing(true); else void fix(); }}>
      {sending && !choosing ? 'Sending…' : label}
    </Button>,
    said: disabled ?? (sent && <>Sent to the developer{task !== null && <> · <button type="button" className="sh-quiet merge-box__link"
      onClick={() => zoomReference({ kind: 'task', workspaceId: task.workspaceId, taskId: task.taskId })}>Open task</button></>}</>),
    choice: choosing && <LaunchChoice workspaceId={target.workspaceId} sending={sending} onStart={launch => { void fix(launch); }}
      onCancel={() => { setChoosing(false); setError(null); }} />,
    error: error !== null && <div className="merge-box__error" role="alert">{error}</div>,
  };
}

/** Asks the developer agent to rebase and resolve the conflicts. `files` is null while they load or when they could not be read; the request then names none. */
export const useConflictFix = (target: ConflictFixTarget | null, repo: string, number: number, base: string, files: string[] | null) =>
  useTaskFix({ target, repo, number, label: 'Fix conflicts', keyPrefix: 'conflict-fix:', message: () => conflictFixPrompt({ repo, number, base, files: files ?? [] }) });

/** The request to fix the conflicts as a row of the merge box, which says what the agent will do. */
export function ConflictFixRow({ target, repo, number, base, files }: {
  target: ConflictFixTarget;
  repo: string;
  number: number;
  base: string;
  files: string[] | null;
}) {
  const { button, said, choice, error } = useConflictFix(target, repo, number, base, files);
  const count = files?.length ?? 0;
  return <div className="merge-box__fix">
    <div className="merge-box__fix-row">
      <Bot className="merge-box__mark is-link" aria-hidden="true" />
      <div className="merge-box__fix-text">
        <span>Ask the developer agent to fix the conflicts</span>
        <span className="merge-box__quiet">{said || `Rebases onto ${base}${count === 0 ? '' : ` and resolves ${count} file${count === 1 ? '' : 's'}`}`}</span>
      </div>
      {button}
    </div>
    {choice}
    {error}
  </div>;
}

function LaunchChoice({ workspaceId, sending, onStart, onCancel }: {
  workspaceId: string;
  sending: boolean;
  onStart: (launch: { laneId: string; model: string; effort: string | null }) => void;
  onCancel: () => void;
}) {
  const choice = useLaunchChoice(workspaceId);
  return <div className="merge-box__launch" onKeyDown={event => {
    if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); onCancel(); }
  }}>
    <LaunchFields {...choice} fieldClassName="merge-box__choice" />
    <div className="merge-box__launch-actions">
      <Button variant="outline" size="sm" type="button" className="sh-btn" onClick={onCancel}>Cancel</Button>
      <Button size="sm" type="button" className="sh-btn is-primary" disabled={sending || !launchReady(choice.providers, choice.laneId, choice.model)}
        onClick={() => onStart(choice.launch)}>{sending ? 'Starting…' : 'Start and send'}</Button>
    </div>
  </div>;
}
