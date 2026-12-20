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
import { useAsyncAction } from '../useAsyncAction';
import { useState } from 'react';
import { ArrowUpRight, Lock, Play } from 'lucide-react';
import { SourceIcon } from '../cards/Card';
import { OfferForm } from './Cards';
import { FileChips, sentFiles } from './MessageFiles';
import type { AgendaTargetDto, AssistantItemDto } from '../types';

/**
 * A new issue the assistant drafted. The user edits its title and description, and Create makes it a local Epic and publishes
 * it to the repository as an issue, the way a work item is pushed. The assistant creates nothing; only this click writes.
 * Once it is created, its receipt says so and the draft goes.
 */
export default function DraftCard({ item, created, onCreated, onOpen }: {
  item: AssistantItemDto;
  created: boolean;
  onCreated: () => void;
  onOpen: (target: AgendaTargetDto) => void;
}): React.JSX.Element | null {
  const [title, setTitle] = useState(item.text);
  const [body, setBody] = useState(item.draft?.body ?? '');
  const { busy, error, run } = useAsyncAction();
  const [made, setMade] = useState(false);
  const draft = item.draft;
  if (draft === null || created) return null;
  const create = () => run(async () => {
    // The work item's id is the draft's, so a click retried after a failure, even once the panel closed, finds the work it made instead of making more.
    const work = (await window.bridge.listWorkItems(draft.workspaceId)).find(each => each.id === draft.workItemId)
      ?? await window.bridge.createWorkItem(draft.workspaceId, { id: draft.workItemId, epicId: null, title: title.trim(), kind: 'DEVELOP',
        acceptanceCriteria: body.trim(), completionRule: 'MERGED_DELIVERY' });
    // The issue is pushed from the work item as made, so later edits would not reach it.
    setMade(true);
    await window.bridge.setLocalWorkItemEpic(draft.workspaceId, work.id, true);
    if (!work.links.some(link => link.kind === 'ISSUE')) {
      await window.bridge.publishWorkItem(draft.workspaceId, work.id, { source: 'ISSUE', expectedRevision: work.revision });
    }
    await window.bridge.recordAssistantDraft(item.conversationId, item.id);
    onCreated();
  });
  const work: AgendaTargetDto = { kind: 'WORK', workspaceId: draft.workspaceId, repo: null, number: null, id: draft.workItemId, connectionId: null, cloudId: null };
  // Once the work is made, its words are kept: a lock says why they no longer change.
  const locked = made && !busy;
  return (
    <OfferForm label="New issue as an Epic" busy={busy} error={error} ready={title.trim() !== ''} save="Create issue" saving="Creating…" onSave={() => void create()}
      head={<div className="assistant-draft__head">
        <SourceIcon source="issue" />
        <span>New issue as an Epic</span>
        <span className="assistant-spacer" />
        <span className="assistant-draft__repo">{draft.repository}</span>
      </div>}
      note={<>
        {made ? <Lock size={12} aria-hidden="true" /> : <ArrowUpRight size={12} aria-hidden="true" />}
        <span className="assistant-draft__note">{made ? 'Saved as a local Epic' : 'Creates the issue in the repository'}</span>
      </>}
      // A push whose outcome is unknown is linked or pushed again from the work item's own page.
      actions={made && error !== null && <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost assistant-draft__open"
        onClick={() => onOpen(work)}>Open work item</Button>}>
      <span className="assistant-draft__field">
        <input className="assistant-draft__title" aria-label="Issue title" value={title} maxLength={200} disabled={busy || made} onChange={event => setTitle(event.target.value)} />
        {locked && <Lock className="assistant-draft__lock" size={12} aria-hidden="true" />}
      </span>
      <span className="assistant-draft__field">
        <textarea className="assistant-draft__body" aria-label="Issue description" value={body} rows={4} disabled={busy || made} onChange={event => setBody(event.target.value)} />
        {locked && <Lock className="assistant-draft__lock" size={12} aria-hidden="true" />}
      </span>
    </OfferForm>
  );
}

/** The most notes a task reads before the user's words; the backend's AssistantActions.NOTES. */
const NOTES = 4000;

/**
 * A task the Assistant drafted on the user's words, with the notes it reads first, for the user to look over. Their words stay the request,
 * the only words that can ask for a push or a comment; the notes are context. Start starts it once, however often it is clicked.
 */
export function TaskDraftCard({ item, started, onStarted }: { item: AssistantItemDto; started: boolean; onStarted: () => void }): React.JSX.Element | null {
  const [words, setWords] = useState(item.text);
  const [notes, setNotes] = useState(item.taskDraft?.notes ?? '');
  const { busy, error, run } = useAsyncAction();
  const draft = item.taskDraft;
  if (draft == null || started) return null;
  const start = () => run(async () => {
    await window.bridge.startAssistantDraft(item.conversationId, item.id, words.trim(), notes.trim());
    onStarted();
  });
  return (
    <OfferForm label="New task" busy={busy} error={error} ready={words.trim() !== ''} save="Start task" saving="Starting…" onSave={() => void start()}
      head={<div className="assistant-draft__head">
        <Play size={14} aria-hidden="true" />
        <span>New task</span>
        <span className="assistant-spacer" />
        <span className="assistant-draft__repo">{draft.repository}</span>
      </div>}
      note={<span className="assistant-draft__note">Only your words can ask for a push; the notes are context</span>}>
      <label className="assistant-draft__field">
        <span className="assistant-draft__caption">Your words</span>
        <textarea className="assistant-draft__body assistant-draft__words" aria-label="Your words" value={words} rows={1} disabled={busy}
          onChange={event => setWords(event.target.value)} />
      </label>
      <FileChips files={sentFiles(item.files)} />
      <label className="assistant-draft__field">
        <span className="assistant-draft__caption">Notes for the task</span>
        <textarea className="assistant-draft__body" aria-label="Notes for the task" value={notes} rows={6} maxLength={NOTES} disabled={busy}
          onChange={event => setNotes(event.target.value)} />
      </label>
    </OfferForm>
  );
}
