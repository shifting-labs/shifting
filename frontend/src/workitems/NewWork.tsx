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
import { ArrowUp, LockKeyhole, Sparkles } from 'lucide-react';
import { SourceIcon } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import type { JiraConnection } from '../jira/contracts';
import { useAsyncAction } from '../useAsyncAction';
import type { WorkspaceDto } from '../types';
import CreateEpicDialog from '../workspaces/CreateEpicDialog';
import { GOALS_CHANGED } from './changes';
import type { UnifiedWorkItem, WorkDraftMessage, WorkItemDto } from './contracts';
import { KIND_LABELS } from './model';

/** Where new work goes: kept local, an issue on GitHub or GitLab, a Jira ticket, or a local Epic. */
export type Destination = 'LOCAL' | 'GITHUB' | 'GITLAB' | 'JIRA' | 'EPIC';
const NAMES: Record<Exclude<Destination, 'EPIC'>, string> = { LOCAL: 'Local work item', GITHUB: 'GitHub issue', GITLAB: 'GitLab issue', JIRA: 'Jira ticket' };

/**
 * A new work item, issue or ticket, filled in by hand or drafted by the agent from `words`. Nothing leaves Shifting until Create; an issue or ticket
 * is made by saving the work locally and pushing it, so its local record keeps the links and close rule.
 */
export default function NewWork({ destination: initial, words, workspace, workspaces, epics, jiraConnected, onClose, onCreated }: {
  destination: Destination; words?: string; workspace: WorkspaceDto | null; workspaces: WorkspaceDto[]; epics: UnifiedWorkItem[]; jiraConnected: boolean;
  onClose: () => void; onCreated: (id: string) => Promise<void>;
}) {
  const [destination, setDestination] = useState<Exclude<Destination, 'EPIC'>>(initial === 'EPIC' ? 'LOCAL' : initial);
  const [owner, setOwner] = useState(workspace?.id ?? '');
  const [title, setTitle] = useState('');
  const [body, setBody] = useState('');
  const [kind, setKind] = useState<WorkItemDto['kind']>('DEVELOP');
  const [epic, setEpic] = useState('');
  const [ask, setAsk] = useState(true);
  const [connections, setConnections] = useState<JiraConnection[]>([]);
  const [site, setSite] = useState('');
  const [project, setProject] = useState('');
  const [types, setTypes] = useState<{ id: string; name: string }[]>([]);
  const [type, setType] = useState('');
  const [conversation, setConversation] = useState<WorkDraftMessage[]>([]);
  const [reply, setReply] = useState('');
  const [itemId] = useState(() => crypto.randomUUID());
  const { busy, error, setError, run } = useAsyncAction();
  const drafting = useAsyncAction();
  const issue = destination === 'GITHUB' || destination === 'GITLAB';
  const choices = workspaces.filter(value => !issue || value.hostingServer.provider === destination);
  const [connectionId, cloudId] = site.split('/');
  // Switching between GitHub and GitLab narrows the repositories, so a pick the new list doesn't hold moves to its first.
  useEffect(() => { if (workspace === null && !choices.some(value => value.id === owner) && choices[0]) setOwner(choices[0].id); }, [workspace, owner, choices]);
  useEffect(() => {
    if (destination === 'JIRA') void window.bridge.listJiraConnections().then(setConnections, cause => setError(errorMessage(cause)));
  }, [destination, setError]);
  const ask_ = (messages: WorkDraftMessage[]) => drafting.run(async () => {
    setConversation(messages);
    const answer = await window.bridge.draftWork(workspace?.id ?? null, issue ? 'ISSUE' : destination, messages);
    setConversation([...messages, { role: 'AGENT', text: answer.message, ...(answer.draft ? { draft: answer.draft } : {}) }]);
    if (answer.draft) {
      setTitle(answer.draft.title);
      setBody(answer.draft.description);
      setDestination(answer.draft.destination === 'ISSUE' ? (choices.find(value => answer.draft?.repositories.includes(`${value.monitoredOwner}/${value.monitoredRepo}`.toLowerCase()))
        ?.hostingServer.provider ?? (destination === 'GITLAB' ? 'GITLAB' : 'GITHUB')) : answer.draft.destination);
      const first = workspaces.find(value => answer.draft?.repositories[0] === `${value.monitoredOwner}/${value.monitoredRepo}`.toLowerCase());
      if (first && !workspace) setOwner(first.id);
    }
  });
  useEffect(() => { if (words) void ask_([{ role: 'USER', text: words }]); }, []); // eslint-disable-line react-hooks/exhaustive-deps -- drafts once, from the words that opened it
  const loadTypes = () => run(async () => {
    const values = await window.bridge.workItemJiraTypes(owner, connectionId, cloudId, project); setTypes(values); setType(values[0]?.id ?? '');
  });
  const create = () => run(async () => {
    let work = await window.bridge.createWorkItem(owner, { id: itemId, title: title.trim(), kind, acceptanceCriteria: body,
      completionRule: kind === 'DEVELOP' ? 'MERGED_DELIVERY' : 'ACCEPTED_RESULT', ...(epic && destination === 'LOCAL' ? { epicId: epic } : {}) });
    if (destination !== 'LOCAL') {
      work = await window.bridge.publishWorkItem(owner, itemId, destination === 'JIRA'
        ? { source: 'JIRA', expectedRevision: work.revision, connectionId, cloudId, project, issueTypeId: type } : { source: 'ISSUE', expectedRevision: work.revision });
      if (ask) await window.bridge.setWorkItemCloseRule(owner, itemId, work.revision, { mode: 'ASK', status: null, comment: true });
    }
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: owner }));
    await onCreated(itemId);
  });
  if (initial === 'EPIC') {
    const where = workspace?.id ?? owner;
    return where === '' ? <p className="wi-empty">Add a workspace to keep Epics in.</p>
      : <CreateEpicDialog workspaceId={where} marked={new Set(epics.map(row => row.id))} jiraConnected={jiraConnected} onClose={onClose}
        onCreated={created => { void onCreated(created.kind === 'local' ? created.itemId : '').catch(() => {}); }} />;
  }
  const name = NAMES[destination];
  const target = choices.find(value => value.id === owner);
  const ready = !busy && !drafting.busy && target !== undefined && title.trim() !== '' && (destination !== 'JIRA' || type !== '');
  return <div className="wi-new-work">
    {conversation.length > 0 && <section className="wi-talk" aria-label="Conversation with the agent">
      {conversation.map((message, index) => message.role === 'USER'
        ? <p key={index} className="wi-talk__you">{message.text}</p>
        : <div key={index} className="wi-talk__agent"><span className="wi-ai"><Sparkles size={14} aria-hidden="true" />Agent</span><p>{message.text}</p></div>)}
      {drafting.busy && <p className="wi-muted" role="status">Drafting…</p>}
      {drafting.error && <p className="wi-error" role="alert">{drafting.error}</p>}
      <form className="wi-talk__reply" onSubmit={event => { event.preventDefault(); if (reply.trim()) { void ask_([...conversation, { role: 'USER', text: reply.trim() }]); setReply(''); } }}>
        <input className="wi-input" aria-label="Ask for changes" placeholder="Ask for changes to the draft" value={reply} disabled={drafting.busy || busy} onChange={event => setReply(event.target.value)} />
        <Button size="icon-sm" type="submit" aria-label="Revise draft" title="Revise draft" disabled={drafting.busy || busy || !reply.trim()}><ArrowUp size={16} aria-hidden="true" /></Button>
      </form>
    </section>}
    <form className="wi-form" onSubmit={event => { event.preventDefault(); if (ready) void create(); }}>
      {/* A reply can replace the text and destination. Keep Cancel available while it arrives. */}
      <fieldset disabled={drafting.busy || busy}>
        <header className="wi-form__head"><h2>{conversation.length > 0 ? 'Draft' : 'New work item'}</h2>
          <div role="radiogroup" aria-label="Create as" className="wi-segmented">
            {(['LOCAL', ...[...new Set(workspaces.map(value => value.hostingServer.provider))].sort(), ...(jiraConnected || destination === 'JIRA' ? ['JIRA'] as const : [])] as const).map(value =>
              <button key={value} type="button" role="radio" aria-checked={destination === value} onClick={() => { setDestination(value); setTypes([]); setType(''); }}>
                {value === 'LOCAL' ? <LockKeyhole size={14} aria-hidden="true" /> : <SourceIcon source={value === 'JIRA' ? 'jira' : 'issue'} size={14} />}{NAMES[value]}</button>)}
          </div>
        </header>
        <div className="wi-grid">
          {workspace === null && <label className="wi-field"><span className="wi-label">{issue ? 'Repository' : 'Kept in'}</span>
            <select className="wi-select" value={owner} onChange={event => setOwner(event.target.value)}>
              {choices.map(value => <option key={value.id} value={value.id}>{value.monitoredOwner}/{value.monitoredRepo}</option>)}
            </select></label>}
          {destination === 'JIRA' && <>
            <label className="wi-field"><span className="wi-label">Site</span><select className="wi-select" value={site} onChange={event => { setSite(event.target.value); setTypes([]); setType(''); }}>
              <option value="">Choose a site</option>
              {connections.filter(value => value.state === 'connected').flatMap(connection => connection.sites.map(value =>
                <option key={`${connection.id}/${value.id}`} value={`${connection.id}/${value.id}`}>{value.name}</option>))}
            </select></label>
            <label className="wi-field"><span className="wi-label">Project</span><input className="wi-input" placeholder="DEMO" value={project}
              onChange={event => { setProject(event.target.value.toUpperCase()); setTypes([]); setType(''); }} onBlur={() => { if (site && project && types.length === 0) void loadTypes(); }} /></label>
            <label className="wi-field"><span className="wi-label">Type</span><select className="wi-select" value={type} disabled={types.length === 0} onChange={event => setType(event.target.value)}>
              {types.length === 0 && <option value="">Choose a site and project</option>}
              {types.map(value => <option key={value.id} value={value.id}>{value.name}</option>)}
            </select></label>
          </>}
          {destination === 'LOCAL' && <>
            <label className="wi-field"><span className="wi-label">Kind</span><select className="wi-select" value={kind} onChange={event => setKind(event.target.value as WorkItemDto['kind'])}>
              {Object.entries(KIND_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
            <label className="wi-field"><span className="wi-label">Epic</span><select className="wi-select" value={epic} onChange={event => setEpic(event.target.value)}>
              <option value="">No epic</option>
              {epics.filter(row => (row.workspaceId ?? row.work?.workspaceId) === owner).map(row => <option key={row.id} value={row.work?.isEpic ? `LOCAL:${row.id}` : row.id}>{row.title}</option>)}
            </select></label>
          </>}
        </div>
        <label className="wi-field"><span className="wi-label">Title</span>
          <input className="wi-input" autoFocus={!words} required maxLength={500} placeholder="What should change?" value={title} onChange={event => setTitle(event.target.value)} /></label>
        <label className="wi-field"><span className="wi-label">Description</span>
          <textarea className="wi-input" rows={5} maxLength={65536} value={body} onChange={event => setBody(event.target.value)}
            placeholder="Context and acceptance criteria" /></label>
        {destination !== 'LOCAL' && <label className="wi-check"><input type="checkbox" checked={ask} onChange={event => setAsk(event.target.checked)} />
          Ask me to close it when all linked work is done</label>}
      </fieldset>
      {error && <p className="wi-error" role="alert">{error}</p>}
      <footer className="wi-form__foot">
        <span className="wi-muted">{destination === 'LOCAL' ? 'Only on this Mac' : destination === 'JIRA'
          ? project ? `Jira project ${project}` : 'Choose a Jira site and project.'
          : target ? `Publishes to ${target.monitoredOwner}/${target.monitoredRepo}` : 'Choose a repository.'}</span>
        <Button variant="ghost" size="sm" type="button" disabled={busy} onClick={onClose}>Cancel</Button>
        <Button size="sm" type="submit" disabled={!ready}>{busy ? 'Creating…' : destination === 'LOCAL' ? 'Save locally' : `Create ${name}`}</Button>
      </footer>
    </form>
  </div>;
}
