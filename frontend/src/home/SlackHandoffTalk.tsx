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

import { relativeTime } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import { Bot, Check, Circle, CircleAlert, CircleStop, ExternalLink, LoaderCircle, Lock, MessageCircleQuestion, Sparkles, type LucideIcon } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { PendingApprovalCard } from '../agents/AgentConversation';
import { renderMarkdown } from '../agents/markdown';
import { errorMessage } from '../errorMessage';
import type { AgentPendingApprovalDto, SlackHandoffDto } from '../types';
import { workspaceAgentTaskRoute } from '../workspaces/model';
import type { ThreadMessage } from './askInCard';
import { Fold, FoldEnd, Folds } from './Folds';

/** The agent's answer and its evidence, when it kept to the shape its brief asks for; a message that did not is all answer. */
export function answerParts(text: string): { answer: string; evidence: string | null } {
  const answer = /^#{1,3}\s*Answer\s*$/mi.exec(text);
  if (answer === null) return { answer: text.trim(), evidence: null };
  const rest = text.slice(answer.index + answer[0].length);
  const evidence = /^#{1,3}\s*Evidence\s*$/mi.exec(rest);
  return evidence === null ? { answer: rest.trim(), evidence: null }
    : { answer: rest.slice(0, evidence.index).trim(), evidence: rest.slice(evidence.index + evidence[0].length).trim() || null };
}

/** A done step reads "step — result"; the result is its quiet second part. */
export function stepParts(text: string): { step: string; result: string | null } {
  const at = text.indexOf(' — ');
  return at < 0 ? { step: text, result: null } : { step: text.slice(0, at), result: text.slice(at + 3) };
}

/** Whether the task is still working on the question, so the card has no place in Decide until it needs the user. */
export const handoffLive = (handoff: SlackHandoffDto | null): boolean => handoff?.status === 'STARTING' || handoff?.status === 'RUNNING';

/** Whether the task needs the user, answered or could not start, which brings its card back to the front of Decide. */
export const handoffBack = (handoff: SlackHandoffDto | null): boolean => handoff?.status === 'NEEDS_YOU' || handoff?.status === 'ANSWERED' || handoff?.status === 'FAILED';

/** The Decide bar's words for a working hand-off: its task, how far it is, and for how long. */
export function handoffChip(handoff: SlackHandoffDto, now: number): string {
  const done = handoff.steps.filter(step => step.state === 'COMPLETED').length;
  return [handoff.title, handoff.steps.length === 0 ? null : `${done} of ${handoff.steps.length}`, relativeTime(handoff.at, { suffix: false, now })]
    .filter(Boolean).join(' · ');
}

/** The fold's one line: who has the question now, and how far it is. */
export function handoffLine(handoff: SlackHandoffDto | null, handingOff: boolean, now: number): { icon: LucideIcon; tone: string; spin: boolean; text: string } {
  if (handingOff || handoff === null) return { icon: LoaderCircle, tone: 'is-ai', spin: true, text: 'Assistant, handing off · now' };
  const took = relativeTime(handoff.at, { suffix: false, now: handoff.endedAt === null ? now : Date.parse(handoff.endedAt) });
  const done = handoff.steps.filter(step => step.state === 'COMPLETED').length;
  switch (handoff.status) {
    case 'STARTING': return { icon: LoaderCircle, tone: 'is-info', spin: true, text: `Dev agent, starting · ${took}` };
    case 'RUNNING': return { icon: LoaderCircle, tone: 'is-info', spin: true,
      text: handoff.steps.length === 0 ? `Dev agent, running · ${took}` : `Dev agent, running · ${done} of ${handoff.steps.length} · ${took}` };
    case 'NEEDS_YOU': return { icon: MessageCircleQuestion, tone: 'is-warning', spin: false, text: `Dev agent asks · ${took}` };
    case 'ANSWERED': return { icon: Check, tone: 'is-good', spin: false, text: `Dev agent answered · ${took}` };
    case 'STOPPED': return { icon: CircleStop, tone: '', spin: false, text: 'Stopped by you' };
    case 'FAILED': return { icon: CircleAlert, tone: 'is-error', spin: false, text: handoff.steps.length === 0 ? 'Couldn’t start' : 'Dev agent stopped working' };
  }
}

function Chip({ handoff, now }: { handoff: SlackHandoffDto; now: number }) {
  const took = relativeTime(handoff.at, { suffix: false, now });
  const chip: Record<SlackHandoffDto['status'], [LucideIcon, string, string] | null> = {
    STARTING: [LoaderCircle, 'is-info', 'Starting'], RUNNING: [LoaderCircle, 'is-info', `Running · ${took}`], NEEDS_YOU: [MessageCircleQuestion, 'is-warning', 'Needs you'],
    STOPPED: [CircleStop, '', 'Stopped'], FAILED: [CircleAlert, 'is-error', 'Couldn’t start'], ANSWERED: null,
  };
  const shown = chip[handoff.status];
  if (shown === null) return null;
  const [Icon, tone, words] = shown;
  return <span className={`slack-chip ${tone}`}><Icon size={14} className={Icon === LoaderCircle ? 'agt-spin' : undefined} aria-hidden="true" />{words}</span>;
}

/** The task's question that waits on the user, answered here through the task's own approval route. */
function Waiting({ handoff, onAnswered }: { handoff: SlackHandoffDto; onAnswered: () => void }) {
  const [approval, setApproval] = useState<AgentPendingApprovalDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (handoff.turnId === null) return;
    let live = true;
    window.bridge.readAgentPendingApprovals(handoff.taskId, handoff.turnId)
      .then(found => { if (live) setApproval(found.find(each => each.approvalId === handoff.approvalId) ?? null); }, () => {});
    return () => { live = false; };
  }, [handoff.taskId, handoff.turnId, handoff.approvalId]);
  if (approval === null) return null;
  return (
    <div className="slack-task__ask">
      <PendingApprovalCard approval={approval} onDecide={(id, decision, answers) => {
        setError(null);
        window.bridge.resolveAgentApproval(id, decision, answers).then(onAnswered, cause => setError(errorMessage(cause)));
      }} />
      {error !== null && <p className="slack-reply-note is-error" role="alert">{error}</p>}
    </div>
  );
}

function Steps({ handoff }: { handoff: SlackHandoffDto }) {
  if (handoff.status === 'STARTING' && handoff.steps.length === 0) {
    return (
      <ol className="slack-steps">
        <li><Check size={14} className="is-good" aria-hidden="true" /><span>Task created</span></li>
        <li><LoaderCircle size={14} className="is-info agt-spin" aria-hidden="true" /><span>Starting the dev agent</span></li>
      </ol>
    );
  }
  return (
    <ol className="slack-steps">
      {handoff.steps.map((item, index) => {
        const { step, result } = stepParts(item.text);
        const waiting = handoff.status === 'NEEDS_YOU' && item.state === 'IN_PROGRESS';
        return (
          <li key={index} className={item.state === 'PENDING' ? 'is-pending' : undefined}>
            {item.state === 'COMPLETED' ? <Check size={14} className="is-good" aria-hidden="true" />
              : waiting ? <MessageCircleQuestion size={14} className="is-warning" aria-hidden="true" />
              : item.state === 'IN_PROGRESS' ? <LoaderCircle size={14} className="is-info agt-spin" aria-hidden="true" />
              : <Circle size={14} aria-hidden="true" />}
            <span className="slack-steps__step">{step}</span>
            {(result !== null || waiting) && <span className="slack-cap slack-steps__result">{waiting ? 'waiting for you' : result}</span>}
          </li>
        );
      })}
    </ol>
  );
}

/** The agent's answer, its evidence folded, and what the user can do with it. */
function Answer({ card, handoff, now, actions }: { card: string; handoff: SlackHandoffDto; now: number; actions: ReactNode }) {
  const { answer, evidence } = answerParts(handoff.answer ?? '');
  const evidenceLines = evidence === null ? [] : evidence.split('\n').filter(line => line.trim() !== '');
  const took = relativeTime(handoff.at, { suffix: false, now: handoff.endedAt === null ? now : Date.parse(handoff.endedAt) });
  const done = handoff.steps.filter(step => step.state === 'COMPLETED').length;
  return (
    <div className="slack-task">
      <div className="slack-task__row">
        <span className="slack-tile is-good"><Bot size={16} aria-hidden="true" /></span>
        <span className="slack-task__title">Dev agent’s answer</span>
        <span className="slack-cap">{handoff.steps.length === 0 ? took : `${took} · ${done} of ${handoff.steps.length} steps`}</span>
        <OpenTask handoff={handoff} />
      </div>
      <div className="slack-text slack-task__answer">{answer === '' ? <p>The agent ended without an answer. Open the task to see what it did.</p> : renderMarkdown(answer)}</div>
      {evidence !== null && (
        <Folds>
          <Fold item={card} name="evidence" label="Evidence" count={evidenceLines.length} hint={evidenceLines[0]?.replace(/^[-*\d.\s#>]+/, '').replace(/[*_`]/g, '')}>
            {() => <div className="slack-text slack-task__evidence">{renderMarkdown(evidence)}<FoldEnd item={card} name="evidence" label="Fold evidence" /></div>}
          </Fold>
        </Folds>
      )}
      <div className="slack-task__actions">{actions}</div>
    </div>
  );
}

function OpenTask({ handoff }: { handoff: SlackHandoffDto }) {
  if (handoff.workspaceId === null) return null;
  const route = workspaceAgentTaskRoute(handoff.workspaceId, handoff.taskId);
  return (
    <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => { window.location.hash = route; }}>
      Open task<ExternalLink size={14} aria-hidden="true" />
    </Button>
  );
}

/**
 * The card's private talk with the Assistant about its question: the user's words, then the one task it started, live from the task, with
 * the agent's steps, the question it waits on, or its answer. Only the user sees it; nothing here reaches Slack.
 */
export function SlackHandoffTalk({ card, asker, handoff, messages, handingOff, now, answerActions, ticket, onRetry, onContinue, onChanged }: {
  card: string;
  /** Whose question it is, as the header names it. */
  asker: string;
  handoff: SlackHandoffDto | null;
  messages: ThreadMessage[];
  handingOff: boolean;
  now: number;
  /** Use as reply, Draft Jira ticket and Ask a follow-up, under the answer. */
  answerActions: ReactNode;
  /** The ticket drafted from the answer, or the one created. */
  ticket: ReactNode;
  /** Sends the user's last words again, after a hand-off that could not start. */
  onRetry: (() => void) | null;
  /** Tells a stopped task to go on. */
  onContinue: () => void;
  /** Reads the card again after an answer or Stop changed its task. */
  onChanged: () => void;
}) {
  const [stopping, setStopping] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const line = handoffLine(handoff, handingOff, now);
  const mine = messages.filter(message => message.mine);
  // Without a task, what the Assistant said is why: a setting that is off, or an agent that is not ready.
  const said = handoff === null && !handingOff ? messages.filter(message => !message.mine).at(-1) ?? null : null;
  const stop = () => {
    if (handoff?.turnId == null) return;
    setStopping(true);
    setError(null);
    window.bridge.cancelAgentTurn(handoff.turnId).then(onChanged, cause => setError(errorMessage(cause))).finally(() => setStopping(false));
  };
  const live = handoffLive(handoff) || handoff?.status === 'NEEDS_YOU';
  return (
    <Folds>
      <Fold item={card} name="conversations" label="Conversations" count={1}
        hint={<span className={`slack-talk-line ${line.tone}`}><line.icon size={14} className={line.spin ? 'agt-spin' : undefined} aria-hidden="true" />{line.text}</span>}>
        {() => (
          <section className="slack-private" aria-label="Assistant and dev agent, only you see this">
            <header className="slack-private__head">
              <Sparkles size={16} className="is-ai" aria-hidden="true" /><span>Assistant</span>
              <span className="slack-cap slack-private__about">on {asker}’s question</span>
              <span className="slack-cap slack-private__only"><Lock size={12} aria-hidden="true" />Only you see this</span>
            </header>
            {mine.map(message => <p key={message.id} className="slack-bubble">{message.text}</p>)}
            {handingOff && handoff === null && (
              <div className="slack-handing" role="status" aria-live="polite">
                <LoaderCircle size={14} className="is-ai agt-spin" aria-hidden="true" /><span>Handing off</span>
                <span className="slack-cap">picking an agent and writing its brief</span>
              </div>
            )}
            {said !== null && <div className={`slack-text slack-said${said.failed ? ' is-error' : ''}`}>{renderMarkdown(said.text)}</div>}
            {handoff !== null && handoff.status !== 'ANSWERED' && <>
              <p className="slack-said">{handoff.plan}</p>
              <div className="slack-task" aria-live="polite">
                <div className="slack-task__row">
                  <span className={`slack-tile${handoff.status === 'NEEDS_YOU' ? ' is-warning' : handoff.status === 'FAILED' ? ' is-error' : ''}`}>
                    {handoff.status === 'NEEDS_YOU' ? <MessageCircleQuestion size={16} aria-hidden="true" /> : <Bot size={16} aria-hidden="true" />}
                  </span>
                  <div className="slack-task__name">
                    <span className="slack-task__title">{handoff.title}</span>
                    <span className="slack-cap">{['Dev agent', handoff.agent, handoff.model, handoff.repository, handoff.branch].filter(Boolean).join(' · ')}</span>
                  </div>
                  <Chip handoff={handoff} now={now} />
                  <OpenTask handoff={handoff} />
                  {live && (
                    <Button variant="ghost" size="icon-sm" type="button" className="upfront-button" aria-label="Stop the task" title="Stop the task"
                      disabled={stopping || handoff.turnId === null} onClick={stop}>
                      <CircleStop size={14} aria-hidden="true" />
                    </Button>
                  )}
                </div>
                {handoff.status === 'FAILED' ? <p className="slack-reply-note is-error">{handoff.reason ?? 'The task could not start.'}</p> : <Steps handoff={handoff} />}
                {handoff.status === 'NEEDS_YOU' && <Waiting handoff={handoff} onAnswered={onChanged} />}
                {handoff.status === 'STOPPED' && (
                  <div className="slack-task__actions"><Button variant="outline" size="sm" type="button" className="upfront-button" onClick={onContinue}>Continue</Button></div>
                )}
                {handoff.status === 'FAILED' && onRetry !== null && (
                  <div className="slack-task__actions"><Button variant="outline" size="sm" type="button" className="upfront-button" onClick={onRetry}>Try again</Button></div>
                )}
              </div>
            </>}
            {handoff?.status === 'ANSWERED' && <Answer card={card} handoff={handoff} now={now} actions={answerActions} />}
            {ticket}
            {error !== null && <p className="slack-reply-note is-error" role="alert">{error}</p>}
            <FoldEnd item={card} name="conversations" label="Fold conversations" />
          </section>
        )}
      </Fold>
    </Folds>
  );
}
