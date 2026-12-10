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
import { useEffect, useState } from 'react';
import { CircleCheck } from 'lucide-react';
import { zoomReference } from '../githubReference';
import { useAsyncAction } from '../useAsyncAction';
import { GOALS_CHANGED } from '../workitems/changes';
import type { WorkItemDto } from '../workitems/contracts';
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
  return jira ? `Move ${closing.source} to ${closing.rule.status ?? 'Done'}` : `Close ${closing.source}`;
}

/** One close in Decide: what is done, and the click that closes it or puts it off. */
export function CloseDecideCard({ work }: { work: WorkItemDto }) {
  const closing = work.closing;
  const { busy, error, run } = useAsyncAction();
  if (!closing) return null;
  const act = (dismiss: boolean) => run(async () => {
    if (dismiss) await window.bridge.dismissWorkItemClose(work.workspaceId, work.id);
    else await window.bridge.closeWorkItemSource(work.workspaceId, work.id);
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: work.workspaceId }));
  });
  return <article className="card close-decide" aria-label={`${closeVerb(work)}?`}>
    <header className="close-decide__kind"><CircleCheck size={14} aria-hidden="true" />{closing.stage === 'FAILED' ? 'Close failed' : 'Ready to close'}</header>
    <h2>{closeVerb(work)}?</h2>
    <p className="close-decide__title">{work.title}</p>
    <p className="close-decide__detail">{closing.detail}</p>
    {error && <p className="close-decide__error" role="alert">{error}</p>}
    <footer className="close-decide__actions">
      <Button size="sm" type="button" disabled={busy} onClick={() => void act(false)}>{closing.stage === 'FAILED' ? 'Try again' : closeVerb(work)}</Button>
      <Button variant="ghost" size="sm" type="button" disabled={busy} onClick={() => void act(true)}>Not now</Button>
      <Button variant="ghost" size="sm" type="button" onClick={() => zoomReference({ kind: 'work', workspaceId: work.workspaceId, itemId: work.id })}>Open</Button>
    </footer>
  </article>;
}
