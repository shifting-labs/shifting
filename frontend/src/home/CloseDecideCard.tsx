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
import { Button, RepoMark } from '@shifting/ui/slate';
import { useEffect, useState } from 'react';
import { ArrowUpRight, Check, CircleCheck, CircleX, ListChecks, RotateCcw } from 'lucide-react';
import { AnswerButtons, useAnswer } from '../assistant/Cards';
import { zoomReference } from '../githubReference';
import { useAsyncAction } from '../useAsyncAction';
import { GOALS_CHANGED } from '../workitems/changes';
import type { WorkItemDto } from '../workitems/contracts';
import { DecisionHead } from './HomeCard';
import '../css/close-decide.css';

/** Work whose issue or ticket waits on the user, as Decide lists it: ready while its rule asks first, or a close that failed. */
export function useReadyToClose(): WorkItemDto[] {
  const [items, setItems] = useState<WorkItemDto[]>([]);
  useEffect(() => {
    let active = true;
    // No banner when this read fails: Decide simply shows no close cards until the next read.
    const read = () => { void window.bridge.workItemsReadyToClose?.().then(value => { if (active) setItems(Array.isArray(value) ? value : []); }, () => undefined); };
    read();
    window.addEventListener(GOALS_CHANGED, read);
    window.addEventListener('focus', read);
    return () => { active = false; window.removeEventListener(GOALS_CHANGED, read); window.removeEventListener('focus', read); };
  }, []);
  return items;
}

/** The words of a close: a Jira ticket moves to its status, an issue closes. */
export function closeVerb(work: WorkItemDto): string {
  const closing = work.closing;
  if (!closing) return work.title;
  const jira = work.links.some(link => link.kind === 'JIRA');
  return jira ? `Move ${closing.source} to ${closing.rule.status ?? 'Done'}` : `Close issue ${closing.source}`;
}

/**
 * One close in Decide, with no activity to show: the work, its repository and the merge that finished it, the close it asks for and
 * why, then Close or Not now. A close that failed says why and offers Try again.
 */
export function CloseDecideCard({ work }: { work: WorkItemDto }) {
  const closing = work.closing;
  const { busy, error, run } = useAsyncAction();
  const answer = useAnswer();
  if (!closing) return null;
  const failed = closing.stage === 'FAILED';
  const jira = work.links.some(link => link.kind === 'JIRA');
  const open = () => zoomReference({ kind: 'work', workspaceId: work.workspaceId, itemId: work.id });
  const act = (dismiss: boolean) => run(async () => {
    if (dismiss) await window.bridge.dismissWorkItemClose(work.workspaceId, work.id);
    else await window.bridge.closeWorkItemSource(work.workspaceId, work.id);
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: work.workspaceId }));
  });
  // Only what the work's links hold: the repository of its issue or pull requests, and the newest merge among them.
  const repo = work.links.map(link => /^([^#\s]+\/[^#\s]+)#\d+$/.exec(link.key)?.[1]).find(found => found !== undefined);
  const merge = work.links.flatMap(link => link.kind === 'PULL_REQUEST' && link.state === 'MERGED' && link.activity !== null ? [link.activity] : [])
    .sort((one, other) => Date.parse(other.at) - Date.parse(one.at))[0];
  const why = error ?? (failed ? closing.detail : null);
  return <article className="upfront-pick is-sheet is-request close-decide" aria-label={`${closeVerb(work)}?`}>
    <DecisionHead mark={ListChecks} kind="Work" title={work.title} open={{ label: 'Open the work', run: open }}
      facts={(repo !== undefined || merge !== undefined) && <>
        {repo !== undefined && <span className="decision-card__repo"><RepoMark repo={repo} size={16} decorative />{repo}</span>}
        {merge !== undefined && <span title={new Date(merge.at).toLocaleString()}>{merge.text} {relativeTime(merge.at, { style: 'long' })}</span>}
      </>}
      ask={failed ? { icon: CircleX, tone: 'bad', text: jira ? `Moving ${closing.source} to ${closing.rule.status ?? 'Done'} failed.` : `Closing issue ${closing.source} failed.` }
        : { icon: CircleCheck, tone: 'good', text: `${closeVerb(work)}?` }}
      needs={failed ? undefined : closing.detail} />
    <div ref={answer.ref} className="decision-answer">
      {why !== null && <div className="close-decide__why" role="alert"><CircleX size={16} aria-hidden="true" /><span>{why}</span></div>}
      <AnswerButtons end={<Button variant="ghost" size="sm" type="button" className="upfront-button" title="Open the work here" onClick={open}>
        Open<ArrowUpRight size={14} aria-hidden="true" />
      </Button>}>
        <Button size="sm" type="button" className="upfront-button is-primary" disabled={busy} onClick={() => void act(false)}>
          {failed ? <RotateCcw size={14} aria-hidden="true" /> : <Check size={14} aria-hidden="true" />}
          {failed ? 'Try again' : jira ? closeVerb(work) : `Close ${closing.source}`}
        </Button>
        <Button variant="ghost" size="sm" type="button" className="upfront-button" disabled={busy} onClick={() => void act(true)}>Not now</Button>
      </AnswerButtons>
    </div>
    {answer.jump}
  </article>;
}
