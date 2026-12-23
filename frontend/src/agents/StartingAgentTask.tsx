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
import { Check, CircleDashed, CircleQuestionMark, CircleX, ListEnd } from 'lucide-react';
import { useEffect, useState, type CSSProperties, type JSX, type ReactNode } from 'react';
import { Chevron } from '../Chevron';
import Composer, { StopButton } from '../Composer';
import { laneLabel } from '../settings/model';
import type { AgentTaskDto, AgentTaskStartupPhase, ModelOptionDto, ModelProviderDto } from '../types';
import { useNow } from '../useNow';
import { ConversationQueue, Glyph, Spinner } from './AgentConversation';
import type { DraftImage, TaskModelSelection } from './AgentTasksView';
import ComposerModelControls from './ComposerModelControls';
import { shownPicks } from './composerPicks';
import { ImageAttachment } from './ImageAttachment';
import type { AgentBridgePort } from './model';
import { splitPages } from './pageBlocks';
import PageChips from './PageChips';
import PickedText from './PickedText';
import { prepareAgentInput } from './preparedInput';
import { requestTaskFix } from './taskFix';
import { TaskBar } from './TaskTopBar';
import { formatDuration } from './transcript';
import { WorkItemPrompt, type TaskWorkItem } from './WorkItemPrompt';

/** What the user typed while the task starts: the messages lined up for it, and the words still in the field. */
export type EarlyInput = { messages: string[]; draft: string };
export const NO_EARLY_INPUT: EarlyInput = { messages: [], draft: '' };

/** What got in the way of a start. Until it is `over`, the request is still being settled. */
export type StartTrouble = { label: string; note: string; over: boolean; /** The agent itself could not start. */ agent?: boolean };

/** A start as its page shows it, from the click that sends the first message until the task opens. */
export type TaskStart = {
  phase: AgentTaskStartupPhase | null;
  trouble: StartTrouble | null;
  early: EarlyInput;
  onEarlyChange: (early: EarlyInput) => void;
  /** The user stopped it, and it has not ended yet. */
  stopping: boolean;
  onStop: () => void;
  /** Sends the same message again; absent while something else has to change first. */
  onRetry?: () => void;
  /** Goes back to the composer with everything the user typed. */
  onEdit: () => void;
};

/** A fetch longer than this gets a word on why. */
const SLOW_STEP_MS = 15_000;

/** The creation steps in backend order; the image step exists only when images were attached, and the sign-in only while it waits. */
const STARTUP_STEPS: { phase: AgentTaskStartupPhase; withImages?: true; whileCurrent?: true; label: (provider: string, images: number) => string }[] = [
  { phase: 'PROVIDER', label: provider => `Checking ${provider}` },
  { phase: 'REPOSITORY', label: () => 'Getting the latest commits' },
  { phase: 'WORKTREE', label: () => 'Creating a branch and worktree' },
  { phase: 'ATTACHMENTS', withImages: true, label: (_, images) => images === 1 ? 'Saving 1 picture' : `Saving ${images} pictures` },
  { phase: 'SIGN_IN', whileCurrent: true, label: () => 'Waiting for you to sign in' },
  { phase: 'SESSION', label: () => 'Sending your message' },
];

/** One reported phase places every step: earlier ones are done, later ones pending, none current before the first report. */
export function startupSteps(phase: AgentTaskStartupPhase | null, provider: string, images: number): {
  phase: AgentTaskStartupPhase; label: string; state: 'completed' | 'in-progress' | 'pending';
}[] {
  const steps = STARTUP_STEPS.filter(step => (images > 0 || step.withImages === undefined) && (step.whileCurrent === undefined || step.phase === phase));
  const at = steps.findIndex(step => step.phase === phase);
  return steps.map((step, index) => ({
    phase: step.phase, label: step.label(provider, images),
    state: at !== -1 && index < at ? 'completed' : index === at ? 'in-progress' : 'pending',
  }));
}

/**
 * Lines up what was typed while the task started, in order. Whatever cannot be lined up joins the words still in the field in the
 * task's own composer, so nothing typed is lost. After a stop that is all of it: nothing may run behind the turn the user stopped.
 * `typed` is read as it goes, since the user can type until the task opens.
 */
export async function deliverEarlyInput(bridge: AgentBridgePort, task: AgentTaskDto, typed: { input: EarlyInput }, lineUp = true): Promise<void> {
  let sent = 0;
  try {
    for (; lineUp && sent < typed.input.messages.length; sent++) {
      await requestTaskFix(bridge, new Map(), 'early', task.id, task.workspaceId, typed.input.messages[sent], 'early:');
    }
  }
  catch {
    // The task's composer takes the rest below.
  }
  const rest = [...typed.input.messages.slice(sent), typed.input.draft.trim()].filter(Boolean).join('\n\n');
  if (rest !== '') prepareAgentInput(task.id, rest);
}

/** When each phase was first seen, from the click on. Another try starts over. */
function useReached(phase: AgentTaskStartupPhase | null, over: boolean) {
  const [reached, setReached] = useState(() => [{ phase, at: Date.now() }]);
  useEffect(() => {
    if (over) return;
    const next = { phase, at: Date.now() };
    setReached(current => phase === null ? [next] : current.at(-1)?.phase === phase ? current : [...current, next]);
  }, [over, phase]);
  return reached;
}

function StartLine({ start: { phase, trouble, stopping, onRetry, onEdit }, provider, images, onOpenSettings }: {
  start: TaskStart; provider: string; images: number; onOpenSettings?: () => void;
}): JSX.Element {
  const over = trouble?.over === true;
  const reached = useReached(phase, over);
  const now = useNow(!over);
  if (over) {
    return <div className="agt-starting">
      <div className="agt-starting__line"><Glyph icon={CircleX} className="is-failed" /><span>{trouble.label}</span></div>
      <p className="agt-starting__note" role="alert">{trouble.note}</p>
      <div className="agt-starting__actions">
        {onRetry !== undefined && <Button size="sm" type="button" onClick={onRetry}>Try again</Button>}
        {trouble.agent && onOpenSettings !== undefined && <Button variant="outline" size="sm" type="button" onClick={onOpenSettings}>Open settings</Button>}
        <Button variant="ghost" size="sm" type="button" onClick={onEdit}>{trouble.agent ? 'Pick another agent' : 'Edit message'}</Button>
      </div>
    </div>;
  }
  const steps = startupSteps(phase, provider, images);
  const done = steps.filter(step => step.state === 'completed').length;
  const signIn = phase === 'SIGN_IN' && !stopping;
  const since = (at: number) => formatDuration(now - at);
  const took = (step: AgentTaskStartupPhase): string | null => {
    const index = reached.findLastIndex(each => each.phase === step);
    // A step that ended between two reads was never seen, so its time is not known.
    return index === -1 ? null : index === reached.length - 1 ? since(reached[index].at) : formatDuration(reached[index + 1].at - reached[index].at);
  };
  const note = trouble?.note ?? (signIn ? 'This repository has its own sign-in, open in your browser. The task goes on once you are done.'
    : phase === 'REPOSITORY' && now - reached[reached.length - 1].at > SLOW_STEP_MS ? 'A large repository can take a minute.' : null);
  return <>
    <details className="agt-starting">
      <summary className="agt-starting__line">
        {signIn && <Glyph icon={CircleQuestionMark} className="is-warn" />}
        <span role="status" className={`agt-starting__label${signIn ? '' : ' slate-shimmer'}`}>
          {stopping ? 'Stopping' : trouble?.label ?? steps.find(step => step.state === 'in-progress')?.label ?? 'Starting'}</span>
        <span className="agt-starting__time">{since(reached[0].at)}</span>
        <span className={`agt-plan-line is-${signIn ? 'waiting' : 'running'}`} role="img" aria-label={`${done} of ${steps.length} steps done`}
          style={{ '--steps': steps.length, '--done': done } as CSSProperties} />
        <Chevron />
      </summary>
      <ol className="agt-plan__steps agt-starting__steps" aria-label="Steps">
        {steps.map(step => <li key={step.phase} className={`agt-plan__step is-${step.state}`}>
          {step.state === 'in-progress' ? <span className="agt-icon is-running"><Spinner /></span>
            : <Glyph icon={step.state === 'completed' ? Check : CircleDashed} className={step.state === 'completed' ? 'is-ok' : 'is-pending'} />}
          <span className="agt-plan__text">{step.label}</span>
          {step.state !== 'pending' && <span className="agt-starting__time">{took(step.phase)}</span>}
        </li>)}
      </ol>
    </details>
    {note !== null && <p className="agt-starting__note" role={trouble === null ? undefined : 'alert'}>{note}</p>}
  </>;
}

/** The task's page from the first second: its message, how far the start is, and a composer for what comes next. */
export function StartingAgentTask({ start, draft, images = [], laneId, providers, models, selection, workItem, sourceAttachment, onOpenSettings }: {
  start: TaskStart;
  draft: string;
  images?: DraftImage[];
  laneId: string;
  providers: ModelProviderDto[];
  models: ModelOptionDto[];
  selection: TaskModelSelection | null;
  workItem?: TaskWorkItem | null;
  sourceAttachment?: ReactNode;
  onOpenSettings?: () => void;
}): JSX.Element {
  const { phase, trouble, early, stopping, onEarlyChange, onStop } = start;
  const { words, pages } = splitPages(draft.trim());
  const pictureNames = new Set(pages.flatMap(page => page.kind === 'picture' ? [page.name] : []));
  const shownImages = images.filter(image => !pictureNames.has(image.name));
  const attachments = shownImages.length > 0 && <div className="agt-user__files">
    {shownImages.map(image => <ImageAttachment key={image.id} url={image.url} name={image.name} />)}
  </div>;
  const title = workItem?.work.title ?? (shownPicks(words).text || 'New task');
  const lineUp = (): void => onEarlyChange({ messages: [...early.messages, early.draft.trim()], draft: '' });
  return (
    <div className="agt-screen">
      <TaskBar status={trouble?.over ? null : phase === 'SIGN_IN' && !stopping ? 'needs-you' : 'running'}
        title={<h1 className="task-bar__title is-provisional" title={title}>{title}</h1>} />
      <div className="agt-transcript" aria-label="Starting task conversation">
        <div>
          <div className="agt-user">
            <WorkItemPrompt source={workItem} attachments={attachments}>
              <div className="agt-user__bubble">
                <PageChips pages={pages} thumbnail={name => images.find(image => image.name === name)?.url} />
                {attachments}
                {words !== '' && <div><PickedText text={words} /></div>}
              </div>
            </WorkItemPrompt>
          </div>
          <StartLine start={start} provider={providers.find(candidate => candidate.id === laneId)?.label ?? laneLabel(laneId)}
            images={images.length} onOpenSettings={onOpenSettings} />
        </div>
      </div>
      <div className="agt-bottom">
        {sourceAttachment}
        <ConversationQueue queue={early.messages.map((message, index) => ({ id: String(index), preview: message, state: 'QUEUED' }))}
          running idle={false} resumeBlocked={false}
          onRemove={id => onEarlyChange({ ...early, messages: early.messages.filter((_, index) => String(index) !== id) })} />
        <div className="agt-compose-dock is-task">
          <Composer variant="thin" autoFocus aria-label="Message the agent" placeholder="Line up the next message" value={early.draft}
            onChange={event => onEarlyChange({ ...early, draft: event.target.value })} onSubmit={lineUp} submitEnabled={early.draft.trim() !== ''}
            submitContent={<><ListEnd size={14} aria-hidden="true" />Run next</>} submitLabel="Run next" submitTitle="Runs after the first turn finishes"
            trailingActions={!trouble?.over && <StopButton variant="thin" label="Stop starting this task" title="Stops the start and brings your message back"
              disabled={stopping} onStop={onStop} />}
            end={<ComposerModelControls models={models} model={selection?.model ?? null} effort={selection?.effort} serviceTier={selection?.serviceTier}
              disabled modelLabel="Model and effort" />} />
        </div>
      </div>
    </div>
  );
}
