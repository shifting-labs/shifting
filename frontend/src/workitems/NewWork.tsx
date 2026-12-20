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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { ChevronDown, ChevronLeft, ChevronRight, CircleDot, FolderGit2, Layers, LockKeyhole, Pencil, TriangleAlert } from 'lucide-react';
import { AttachButton } from '../agents/AddWork';
import { AgentSetupNotice, useAgentAvailability } from '../agents/availability';
import { FileChips, useMessageFiles } from '../assistant/MessageFiles';
import { Working } from '../assistant/Transcript';
import { SourceIcon } from '../cards/Card';
import Composer, { StopButton } from '../Composer';
import { errorMessage } from '../errorMessage';
import type { JiraConnection } from '../jira/contracts';
import BetterWordsButton from '../pulls/BetterWordsButton';
import MarkdownBody from '../pulls/MarkdownBody';
import MarkdownEditor from '../pulls/MarkdownEditor';
import type { WorkspaceDto } from '../types';
import { useNow } from '../useNow';
import type { UnifiedWorkItem, WorkItemDto } from './contracts';
import { KIND_LABELS } from './model';
import { askAgent, changeDraft, createWork, dropDraft, placeIn, placesFor, readyToCreate, replacedDrafts, repositoryOf, sendWords, stopAnswer, type Destination,
  type NewWorkDraft } from './workDrafts';

const NAMES: Record<Destination, string> = { LOCAL: 'Local work item', GITHUB: 'GitHub issue', GITLAB: 'GitLab issue', JIRA: 'Jira ticket' };
const CREATE: Record<Destination, string> = { LOCAL: 'Save work item', GITHUB: 'Create issue', GITLAB: 'Create issue', JIRA: 'Create ticket' };
const PLACES: Record<Exclude<Destination, 'LOCAL'>, string> = { GITHUB: 'GitHub', GITLAB: 'GitLab', JIRA: 'Jira' };
/** The backend's WorkDrafts.MAX_TEXT. */
const MAX_WORDS = 8_000;

const destinationIcon = (destination: Destination) => destination === 'LOCAL' ? <LockKeyhole size={16} aria-hidden="true" />
  : destination === 'JIRA' ? <SourceIcon source="jira" size={16} /> : <CircleDot size={16} aria-hidden="true" />;

/** A choice as a button that opens the system's list. */
function Pick({ name, value, options, icon, empty = name, disabled, onChange }: {
  name: string; value: string; options: [string, string][]; icon?: ReactNode; empty?: string; disabled: boolean; onChange: (value: string) => void;
}) {
  const chosen = options.find(([option]) => option === value)?.[1] ?? empty;
  return <span className="wi-chip new-work__pick" title={`${name}: ${chosen}`}>{icon}<span className="wi-chip__value">{chosen}</span><ChevronDown size={14} aria-hidden="true" />
    <select aria-label={name} value={value} disabled={disabled} onChange={event => onChange(event.target.value)}>
      {options.every(([option]) => option !== value) && <option value={value}>{empty}</option>}
      {options.map(([option, label]) => <option key={option} value={option}>{label}</option>)}
    </select></span>;
}

/**
 * New work: where it goes on top, then what was said with the agent, the draft, and the composer to ask for changes. The user alone
 * creates it, with the draft's own button; started by hand it is that draft alone, open to write in.
 */
export default function NewWork({ draft, workspaces, epics, jiraConnected, onBack, onClose, onCreated }: {
  draft: NewWorkDraft; workspaces: WorkspaceDto[]; epics: UnifiedWorkItem[]; jiraConnected: boolean;
  /** Back to the list, where the draft waits. */
  onBack: () => void;
  /** The draft is gone; `kept` is the local record that a failed post left. */
  onClose: (kept: string | null) => void;
  onCreated: (itemId: string) => Promise<void>;
}) {
  const { id, scope, talk, drafted, answering, creating } = draft;
  const change = (next: Partial<NewWorkDraft>) => changeDraft(id, next);
  const input = useRef<HTMLTextAreaElement>(null);
  const answer = useRef<HTMLDivElement>(null);
  const end = useRef<HTMLDivElement>(null);
  const availability = useAgentAvailability(scope ?? undefined);
  const now = useNow(answering !== null);
  const added = useMessageFiles({ files: draft.files, inputRef: input, kept: talk.reduce((sum, said) => sum + (said.files?.length ?? 0), 0),
    change: update => changeDraft(id, current => ({ files: update(current.files) })) });
  const owner = workspaces.find(value => value.id === draft.owner);
  const repository = owner === undefined ? undefined : repositoryOf(owner);
  const started = talk.length > 0 || drafted;
  const waiting = answering !== null;
  const count = talk.length;
  // Words just sent show at the end; an answer from its first line, since the draft under it can be longer than the page.
  useEffect(() => {
    if (count > 0) (waiting ? end : answer).current?.scrollIntoView({ block: waiting ? 'end' : 'start' });
  }, [count, waiting]);

  const send = () => sendWords(id, workspaces);
  const create = () => { if (readyToCreate(draft, workspaces)) void createWork(id, onCreated); };
  const message = { inputRef: input, 'aria-label': 'Describe the work', header: added.chips, onPaste: added.paste, value: draft.words, maxLength: MAX_WORDS, autoFocus: true,
    onChange: (event: { target: { value: string } }) => change({ words: event.target.value }), onSubmit: send, submitEnabled: draft.words.trim() !== '' && !waiting && !creating,
    notice: added.error === null ? undefined : <p className="wi-error" role="alert">{added.error}</p> };
  const attach = <AttachButton title="Add files or photos (⌘U)" enabled={!creating} onAttach={added.attach} />;
  const replaced = replacedDrafts(talk);
  // While the agent revises the draft, it stays over the words that ask for the change.
  const asked = waiting && drafted ? count - 1 : count;
  const said = (from: number, to: number) => talk.slice(from, to).map((each, index) => {
    const at = from + index;
    const old = replaced.get(at);
    return each.role === 'USER'
      ? <div key={at} className="agt-user"><div className="agt-user__bubble"><FileChips files={each.files ?? []} />{each.text}</div></div>
      : <div key={at} ref={at === count - 1 ? answer : undefined} className="new-work__answer">
        <MarkdownBody body={each.text} repository={repository} />
        {old !== undefined && <details className="new-work__old"><summary><ChevronRight size={14} aria-hidden="true" />Draft {[...replaced.keys()].indexOf(at) + 1}</summary>
          <div className="new-work__text"><h3>{old.title}</h3><MarkdownBody body={old.description} repository={repository} /></div></details>}
      </div>;
  });
  return <section className="new-work" aria-label="New work">
    <header className="new-work__head">
      <span className="new-work__back"><Button variant="ghost" size="icon-sm" type="button" aria-label="Back to the list" title="Back to the list" onClick={onBack}>
        <ChevronLeft size={16} aria-hidden="true" /></Button></span>
      <b>New</b>
      <Place draft={draft} workspaces={workspaces} epics={epics} jiraConnected={jiraConnected} change={change} />
      <Button variant="ghost" size="sm" type="button" disabled={creating} onClick={() => {
        const kept = draft.saved?.id ?? null;
        dropDraft(id);
        onClose(kept);
      }}>Cancel</Button>
    </header>
    {!started ? <div className="new-work__start">
      <h2>What should change?</h2>
      {!availability.loading && !availability.development ? <AgentSetupNotice workspaceId={scope ?? undefined} />
        : <Composer variant="fat" {...message} placeholder="Describe the bug or the idea" submitLabel="Ask the agent" submitTitle="Ask the agent (Enter)">{attach}</Composer>}
    </div> : <>
      <div className="new-work__flow"><div className="new-work__column">
        {count > 0 && <div role="log" aria-label="Conversation with the agent">{said(0, asked)}</div>}
        {drafted && <DraftCard draft={draft} workspaces={workspaces} repository={repository} change={change} onCreate={create} onRead={() => input.current?.focus()} />}
        {asked < count && <div role="log" aria-label="What you asked for">{said(asked, count)}</div>}
        {waiting && <div className="new-work__working"><Working label="Working" /><span>{Math.max(0, Math.round((now - answering.since) / 1000))}s</span></div>}
        {draft.unanswered !== null && <div className="new-work__unanswered" role="alert"><span>{draft.unanswered}</span>
          <Button variant="outline" size="sm" type="button" onClick={() => void askAgent(id, workspaces)}>Ask again</Button></div>}
        <div ref={end} />
      </div></div>
      {!draft.byHand && <div className="new-work__foot"><div className="new-work__column">
        <Composer variant="thin" {...message} placeholder={drafted ? 'Ask for a change' : 'Answer the agent'} add={attach} showSubmit={!waiting} submitLabel="Send to the agent"
          submitTitle="Send (Enter)" trailingActions={waiting && <StopButton variant="thin" label="Stop this answer" onStop={() => stopAnswer(id)} />} />
      </div></div>}
    </>}
  </section>;
}

/** Where the work goes, and what that place needs to know. The agent sets the first two from the user's words. */
function Place({ draft, workspaces, epics, jiraConnected, change }: {
  draft: NewWorkDraft; workspaces: WorkspaceDto[]; epics: UnifiedWorkItem[]; jiraConnected: boolean; change: (next: Partial<NewWorkDraft>) => void;
}) {
  const { destination, owner, site, project } = draft;
  const [connections, setConnections] = useState<JiraConnection[]>([]);
  const [types, setTypes] = useState<{ id: string; name: string }[]>([]);
  const [error, setError] = useState<string | null>(null);
  const latest = useRef({ change, type: draft.type });
  useEffect(() => { latest.current = { change, type: draft.type }; });
  useEffect(() => {
    if (destination === 'JIRA') void window.bridge.listJiraConnections().then(setConnections, cause => setError(errorMessage(cause)));
  }, [destination]);
  const sites = connections.filter(value => value.state === 'connected')
    .flatMap(connection => connection.sites.map(value => [`${connection.id}/${value.id}`, value.name] as [string, string]));
  const only = sites.length === 1 ? sites[0][0] : '';
  useEffect(() => { if (site === '' && only !== '') latest.current.change({ site: only }); }, [site, only]);
  // Asked for as the project is typed, so the wait is for the last letter.
  useEffect(() => {
    setTypes([]);
    setError(null);
    if (destination !== 'JIRA' || site === '' || project === '') return;
    let active = true;
    const [connectionId, cloudId] = site.split('/');
    const timer = window.setTimeout(() => void window.bridge.workItemJiraTypes(owner, connectionId, cloudId, project).then(found => {
      if (!active) return;
      setTypes(found);
      if (found.every(value => value.id !== latest.current.type)) latest.current.change({ type: found[0]?.id ?? '' });
    }, cause => { if (active) setError(errorMessage(cause)); }), 400);
    return () => { active = false; window.clearTimeout(timer); };
  }, [destination, owner, site, project]);
  const disabled = draft.creating;
  const providers = [...new Set(workspaces.map(value => value.hostingServer.provider))].sort();
  const destinations: Destination[] = [...providers, ...(jiraConnected || destination === 'JIRA' ? ['JIRA' as const] : []), 'LOCAL'];
  return <div className="new-work__place">
    <Pick name="Create as" value={destination} icon={destinationIcon(destination)} disabled={disabled} options={destinations.map(value => [value, NAMES[value]])}
      onChange={value => change({ ...placeIn(value as Destination, owner, workspaces), refused: null })} />
    {draft.scope === null
      ? <Pick name="Repository" value={owner} icon={<FolderGit2 size={16} aria-hidden="true" />} disabled={disabled} options={placesFor(destination, workspaces).map(value => [value.id, repositoryOf(value)])}
        onChange={value => change({ owner: value, epic: '', refused: null })} />
      : <span className="wi-muted new-work__repository">{workspaces.filter(value => value.id === owner).map(repositoryOf)}</span>}
    {destination === 'LOCAL' && <>
      <Pick name="Kind" value={draft.kind} disabled={disabled} options={Object.entries(KIND_LABELS)} onChange={value => change({ kind: value as WorkItemDto['kind'] })} />
      <Pick name="Epic" value={draft.epic} icon={<Layers size={16} aria-hidden="true" />} disabled={disabled} onChange={value => change({ epic: value })}
        options={[['', 'No epic'], ...epics.filter(row => (row.workspaceId ?? row.work?.workspaceId) === owner)
          .map(row => [row.work?.isEpic ? `LOCAL:${row.id}` : row.id, row.title] as [string, string])]} />
    </>}
    {destination === 'JIRA' && <>
      <Pick name="Site" value={site} empty="Choose a site" disabled={disabled} options={sites} onChange={value => change({ site: value, type: '' })} />
      <input className="wi-input new-work__project" aria-label="Project" placeholder="Project" maxLength={32} value={project} disabled={disabled}
        onChange={event => change({ project: event.target.value.toUpperCase().trim(), type: '' })} />
      {types.length > 0 && <Pick name="Type" value={draft.type} disabled={disabled} options={types.map(value => [value.id, value.name])} onChange={value => change({ type: value })} />}
    </>}
    {error !== null && <span className="wi-error" role="alert">{error}</span>}
  </div>;
}

/** The work as it will read where it goes, or open to edit, over its Create. That row stays in view while the text is longer than the page. */
function DraftCard({ draft, workspaces, repository, change, onCreate, onRead }: {
  draft: NewWorkDraft; workspaces: WorkspaceDto[]; repository: string | undefined; change: (next: Partial<NewWorkDraft>) => void; onCreate: () => void;
  /** Done editing. */
  onRead: () => void;
}) {
  const { destination, editing, creating, answering, refused, saved } = draft;
  const description = useRef<HTMLTextAreaElement>(null);
  const [wording, setWording] = useState<string | null>(null);
  const locked = creating || answering !== null;
  const done = () => {
    change({ editing: false });
    onRead();
  };
  const place = creating ? destination === 'LOCAL' ? 'Saving' : `Creating in ${destination === 'JIRA' ? draft.project : repository}`
    : destination === 'LOCAL' ? 'Only on this Mac'
      : destination === 'JIRA' && draft.type === '' ? 'Choose a Jira site and project'
        : repository === undefined ? 'Choose a repository'
          : `${saved === null ? 'Not' : 'Saved on this Mac, not'} ${destination === 'JIRA' ? 'in' : 'on'} ${PLACES[destination]} yet`;
  return <article className="new-work__draft" aria-label="Draft">
    {editing ? <div className="new-work__edit">
      <input className="wi-input new-work__title" aria-label="Title" placeholder="Title" autoFocus={draft.byHand} maxLength={500} value={draft.title} disabled={creating}
        onChange={event => change({ title: event.target.value })} />
      <MarkdownEditor value={draft.description} onChange={value => change({ description: value })} ariaLabel="Description" placeholder="Add a description" repository={repository}
        textareaRef={description} busy={creating} autoFocus={!draft.byHand} onSubmit={onCreate} onCancel={draft.byHand ? undefined : done} error={wording}
        betterWords={<BetterWordsButton text={draft.description} textareaRef={description} repository={repository} workspaceId={draft.owner} disabled={creating}
          onError={failure => setWording(failure == null ? null : errorMessage(failure))} />}>{null}</MarkdownEditor>
      {destination !== 'LOCAL' && <label className="wi-check"><input type="checkbox" checked={draft.askToClose} disabled={creating} onChange={event => change({ askToClose: event.target.checked })} />
        Ask me to close it when all linked work is done</label>}
    </div> : <div className="new-work__text"><h2>{draft.title}</h2><MarkdownBody body={draft.description} repository={repository} /></div>}
    <footer>
      {refused !== null ? <span className="new-work__refused" role="alert"><TriangleAlert size={16} aria-hidden="true" /><span>{refused}{saved !== null && destination !== 'LOCAL' && ' It is saved on this Mac.'}</span></span>
        : <span className="wi-muted">{place}</span>}
      {!editing ? <Button variant="ghost" size="sm" type="button" disabled={locked} onClick={() => change({ editing: true })}><Pencil size={16} aria-hidden="true" />Edit</Button>
        : !draft.byHand && <Button variant="ghost" size="sm" type="button" disabled={creating} onClick={done}>Done</Button>}
      <Button size="sm" type="button" disabled={!readyToCreate(draft, workspaces)} onClick={onCreate}>{creating ? 'Creating…' : refused !== null ? 'Try again' : CREATE[destination]}</Button>
    </footer>
  </article>;
}
