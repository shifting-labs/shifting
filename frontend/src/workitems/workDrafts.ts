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

import { useSyncExternalStore } from 'react';
import { dropFiles, type MessageFile } from '../assistant/MessageFiles';
import { errorMessage } from '../errorMessage';
import type { WorkspaceDto } from '../types';
import { GOALS_CHANGED } from './changes';
import type { HostingProviderName, WorkDraftDto, WorkDraftMessage, WorkItemDto } from './contracts';

/** Where new work goes: kept local, an issue on GitHub or GitLab, or a Jira ticket. */
export type Destination = 'LOCAL' | HostingProviderName | 'JIRA';

/** New work that is still being written: what was said about it, the draft, and where it goes. Nothing leaves Shifting until it is created. */
export type NewWorkDraft = {
  id: string;
  /** The page it was started on: one workspace's, or null for every repository's. */
  scope: string | null;
  /** Written by the user alone, with no agent. */
  byHand: boolean;
  destination: Destination;
  /** The workspace it is kept in, whose repository gets an issue. */
  owner: string;
  kind: WorkItemDto['kind'];
  epic: string;
  /** A Jira site as its connection and site id, its project, and the work type there. */
  site: string;
  project: string;
  type: string;
  askToClose: boolean;
  talk: (WorkDraftMessage & { files?: readonly MessageFile[] })[];
  /** Whether there is a draft to show; by hand there always is. */
  drafted: boolean;
  title: string;
  description: string;
  editing: boolean;
  /** Words and files not sent yet. */
  words: string;
  files: readonly MessageFile[];
  /** The answer being written. */
  answering: { key: string; since: number } | null;
  /** Why the last message got no answer. */
  unanswered: string | null;
  creating: boolean;
  /** Why it was not created. */
  refused: string | null;
  /** Its local record's id, the same for every try, so a try whose answer was lost never makes a second one. */
  itemId: string;
  /** That record once saved, which a failed post leaves behind. */
  saved: WorkItemDto | null;
};

const BLANK: Omit<NewWorkDraft, 'id' | 'itemId' | 'scope' | 'byHand' | 'destination' | 'owner'> = { kind: 'DEVELOP', epic: '', site: '', project: '', type: '', askToClose: true, talk: [],
  drafted: false, title: '', description: '', editing: false, words: '', files: [], answering: null, unanswered: null, creating: false, refused: null, saved: null };

// They outlive the page, so reading another item or leaving for a pull request loses nothing; quitting the app does.
let drafts: readonly NewWorkDraft[] = [];
const listeners = new Set<() => void>();

const set = (next: readonly NewWorkDraft[]) => {
  drafts = next;
  for (const listener of [...listeners]) listener();
};
const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
};
const find = (id: string) => drafts.find(draft => draft.id === id);

export const useWorkDrafts = (): readonly NewWorkDraft[] => useSyncExternalStore(subscribe, () => drafts, () => drafts);

export const changeDraft = (id: string, change: Partial<NewWorkDraft> | ((now: NewWorkDraft) => Partial<NewWorkDraft>)): void =>
  set(drafts.map(draft => draft.id === id ? { ...draft, ...(typeof change === 'function' ? change(draft) : change) } : draft));

/** Nothing was written in it, so the list doesn't show it and leaving it drops it. */
export const isBlank = (draft: NewWorkDraft): boolean => draft.talk.length === 0 && draft.files.length === 0 && `${draft.words}${draft.title}${draft.description}`.trim() === '';

export const draftName = (draft: NewWorkDraft): string => draft.title.trim() || (draft.talk[0]?.text ?? draft.words).trim() || 'New work';

/** Starts one, letting go of those nothing was written in. */
export function openDraft(start: Pick<NewWorkDraft, 'scope' | 'byHand' | 'destination' | 'owner'>): string {
  const id = crypto.randomUUID();
  set([{ ...BLANK, ...start, id, itemId: crypto.randomUUID(), drafted: start.byHand, editing: start.byHand }, ...drafts.filter(draft => !isBlank(draft))]);
  return id;
}

/** Forgets one, with its files and the answer being written. */
export function dropDraft(id: string): void {
  const draft = find(id);
  if (draft === undefined) return;
  set(drafts.filter(each => each.id !== id));
  dropFiles([...draft.files, ...draft.talk.flatMap(said => said.files ?? [])]);
  if (draft.answering !== null) void window.bridge.stopWorkDraft(draft.answering.key).catch(() => {});
}

export const repositoryOf = (workspace: WorkspaceDto): string => `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;

/** Whether an issue goes there; a GitHub one only to a repository on GitHub, and a GitLab one to GitLab's. */
const takes = (destination: Destination, workspace: WorkspaceDto) => destination === 'LOCAL' || destination === 'JIRA' || workspace.hostingServer.provider === destination;

export const placesFor = (destination: Destination, workspaces: WorkspaceDto[]): WorkspaceDto[] => workspaces.filter(workspace => takes(destination, workspace));

/** The destination, and the repository it was going to when that takes it, else the first that does. */
export const placeIn = (destination: Destination, owner: string, workspaces: WorkspaceDto[]): Pick<NewWorkDraft, 'destination' | 'owner'> => {
  const places = placesFor(destination, workspaces);
  return { destination, owner: places.some(workspace => workspace.id === owner) ? owner : places[0]?.id ?? owner };
};

/** Sends the unsent words to the agent. */
export function sendWords(id: string, workspaces: WorkspaceDto[]): void {
  const draft = find(id);
  if (draft === undefined || draft.words.trim() === '' || draft.answering !== null || draft.creating) return;
  // The agent reads the draft as the user last left it, edits by hand included.
  const last = draft.talk.findLastIndex(said => said.draft !== undefined);
  changeDraft(id, { words: '', files: [], editing: false, talk: [
    ...draft.talk.map((said, index) => index === last ? { ...said, draft: { title: draft.title.trim() || 'Untitled', description: draft.description } } : said),
    { role: 'USER', text: draft.words.trim(), files: draft.files },
  ] });
  void askAgent(id, workspaces);
}

/** Has the agent answer the conversation, which ends with the user's words. */
export async function askAgent(id: string, workspaces: WorkspaceDto[]): Promise<void> {
  const draft = find(id);
  if (draft === undefined) return;
  const key = crypto.randomUUID();
  const owner = workspaces.find(workspace => workspace.id === draft.owner);
  changeDraft(id, { answering: { key, since: Date.now() }, unanswered: null });
  try {
    const reply = await window.bridge.draftWork({
      key, workspaceId: draft.scope, destination: draft.destination === 'GITHUB' || draft.destination === 'GITLAB' ? 'ISSUE' : draft.destination,
      repository: owner === undefined ? null : repositoryOf(owner),
      messages: draft.talk.map(({ role, text, draft: shown }) => ({ role, text, ...(shown ? { draft: shown } : {}) })),
    }, draft.talk.flatMap((said, message) => (said.files ?? []).map(file => ({ id: file.id, title: file.title, message }))));
    if (find(id)?.answering?.key !== key) return;
    const named = draft.scope !== null ? owner
      : workspaces.find(workspace => repositoryOf(workspace).toLowerCase() === reply.repositories[0]) ?? owner;
    const destination = reply.destination === 'ISSUE' ? named?.hostingServer.provider ?? draft.destination : reply.destination;
    changeDraft(id, now => ({
      answering: null,
      talk: [...now.talk, { role: 'AGENT', text: reply.message, ...(reply.draft ? { draft: reply.draft } : {}) }],
      ...(reply.draft ? { drafted: true, title: reply.draft.title, description: reply.draft.description } : {}),
      // A place picked while the agent wrote is the user's newer word.
      ...(now.destination === draft.destination && now.owner === draft.owner ? placeIn(destination, named?.id ?? draft.owner, workspaces) : {}),
    }));
  }
  catch (failure) {
    if (find(id)?.answering?.key === key) changeDraft(id, { answering: null, unanswered: errorMessage(failure) });
  }
}

/** Stops the answer being written and gives the words back, unless others were typed meanwhile. */
export function stopAnswer(id: string): void {
  const draft = find(id);
  if (draft === undefined || draft.answering === null) return;
  void window.bridge.stopWorkDraft(draft.answering.key).catch(() => {});
  const said = draft.talk.at(-1);
  changeDraft(id, { answering: null, ...(said !== undefined && draft.words === '' && draft.files.length === 0
    ? { talk: draft.talk.slice(0, -1), words: said.text, files: said.files ?? [] } : { unanswered: 'Stopped.' }) });
}

/** The drafts a later one replaced, by the place of the message that had them. */
export function replacedDrafts(talk: NewWorkDraft['talk']): Map<number, WorkDraftDto> {
  const shown = talk.flatMap((said, index) => said.draft === undefined ? [] : [{ index, draft: said.draft }]);
  return new Map(shown.filter(({ draft }, at) => {
    const next = shown[at + 1]?.draft;
    return next !== undefined && (next.title !== draft.title || next.description !== draft.description);
  }).map(({ index, draft }) => [index, draft]));
}

export const readyToCreate = (draft: NewWorkDraft, workspaces: WorkspaceDto[]): boolean => !draft.creating && draft.answering === null && draft.drafted && draft.title.trim() !== ''
  && placesFor(draft.destination, workspaces).some(workspace => workspace.id === draft.owner) && (draft.destination !== 'JIRA' || draft.type !== '');

/**
 * Creates the work: an issue or ticket is saved locally and then posted, so its local record keeps the links and the close rule. A post that
 * failed leaves that record, which the next try uses. `onCreated` runs before the draft goes.
 */
export async function createWork(id: string, onCreated: (itemId: string) => Promise<void>): Promise<void> {
  const draft = find(id);
  if (draft === undefined || draft.creating) return;
  changeDraft(id, { creating: true, refused: null });
  try {
    const saved = await save(draft);
    if (draft.destination !== 'LOCAL') {
      const kind = draft.destination === 'JIRA' ? 'JIRA' : 'ISSUE';
      const [connectionId, cloudId] = draft.site.split('/');
      const posted = saved.links.some(link => link.kind === kind) ? saved
        : await window.bridge.publishWorkItem(draft.owner, saved.id, kind === 'JIRA'
          ? { source: 'JIRA', expectedRevision: saved.revision, connectionId, cloudId, project: draft.project, issueTypeId: draft.type } : { source: 'ISSUE', expectedRevision: saved.revision });
      changeDraft(id, { saved: posted });
      if (draft.askToClose) await window.bridge.setWorkItemCloseRule(draft.owner, posted.id, posted.revision, { mode: 'ASK', status: null, comment: true });
    }
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: draft.owner }));
    await onCreated(saved.id);
    dropDraft(id);
  }
  catch (failure) { changeDraft(id, { creating: false, refused: errorMessage(failure) }); }
}

/** The local record: the one an earlier try saved, brought up to the draft, or a new one. */
async function save(draft: NewWorkDraft): Promise<WorkItemDto> {
  const { saved, owner, title, description, kind, epic, destination } = draft;
  const keep = (work: WorkItemDto) => {
    changeDraft(draft.id, { saved: work });
    return work;
  };
  const decide = (work: WorkItemDto, change: { action: 'EDIT' | 'DROP'; title?: string; acceptanceCriteria?: string }) =>
    window.bridge.decideWorkItem(work.workspaceId, work.id, { operationId: crypto.randomUUID(), expectedRevision: work.revision, detail: '', ...change });
  if (saved !== null && saved.workspaceId === owner) {
    return saved.title === title.trim() && saved.acceptanceCriteria === description ? saved
      : keep(await decide(saved, { action: 'EDIT', title: title.trim(), acceptanceCriteria: description }));
  }
  // Another repository was picked after one refused it, and work can't move between workspaces.
  if (saved !== null) await decide(saved, { action: 'DROP' });
  const itemId = saved === null ? draft.itemId : crypto.randomUUID();
  changeDraft(draft.id, { itemId, saved: null });
  return keep(await window.bridge.createWorkItem(owner, { id: itemId, title: title.trim(), kind, acceptanceCriteria: description,
    completionRule: kind === 'DEVELOP' ? 'MERGED_DELIVERY' : 'ACCEPTED_RESULT', ...(epic && destination === 'LOCAL' ? { epicId: epic } : {}) }));
}
