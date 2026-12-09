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
import { LoaderCircle, Play } from 'lucide-react';
import { useEffect, useId, useState } from 'react';
import { SourceIcon } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import type { JiraConnection } from '../jira/contracts';
import type { SlackTicketCreatedDto, SlackTicketDraftDto, SlackTicketDto } from '../types';

/** The labels as typed: words split at commas or spaces, each once. */
export const ticketLabels = (typed: string): string[] => [...new Set(typed.split(/[\s,]+/).map(label => label.trim()).filter(label => label !== ''))];

/**
 * A Jira ticket drafted from the agent's answer, word for word and editable: the site, project and work type start where the user's last
 * ticket from Slack went, and the ticket is theirs. Nothing is created until Create in Jira; the description gets the Slack thread's link.
 */
export function SlackTicketForm({ card, draft, onCreated, onDiscard }: {
  card: string;
  draft: SlackTicketDraftDto;
  onCreated: (created: SlackTicketCreatedDto) => void;
  onDiscard: () => void;
}) {
  const id = useId();
  const [connections, setConnections] = useState<JiraConnection[] | null>(null);
  const [site, setSite] = useState(draft.last === null ? '' : `${draft.last.connectionId}/${draft.last.cloudId}`);
  const [project, setProject] = useState(draft.last?.project ?? '');
  const [types, setTypes] = useState<{ id: string; name: string }[]>([]);
  const [type, setType] = useState(draft.last?.typeId ?? '');
  const [labels, setLabels] = useState(draft.labels.join(', '));
  const [title, setTitle] = useState(draft.title);
  const [description, setDescription] = useState(draft.description);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    window.bridge.listJiraConnections().then(found => {
      if (!live) return;
      const connected = found.filter(connection => connection.state === 'connected');
      setConnections(connected);
      setSite(current => current !== '' ? current : connected[0]?.sites[0] === undefined ? '' : `${connected[0].id}/${connected[0].sites[0].id}`);
    }, cause => { if (live) setError(errorMessage(cause)); });
    return () => { live = false; };
  }, []);
  const [connectionId, cloudId] = site.split('/');
  // A project's work types are read once the project key is whole, as the user leaves its field.
  const [typesFor, setTypesFor] = useState(draft.last === null ? '' : `${site} ${draft.last.project}`);
  useEffect(() => {
    const [where = '', key = ''] = typesFor.split(' ');
    const [connection, cloud] = where.split('/');
    if (!/^[A-Z][A-Z0-9_]*$/.test(key) || connection === undefined || cloud === undefined) return;
    let live = true;
    window.bridge.slackJiraTypes(connection, cloud, key).then(found => {
      if (!live) return;
      setTypes(found);
      setType(current => found.some(each => each.id === current) ? current : found[0]?.id ?? '');
    }, cause => { if (live) setError(errorMessage(cause)); });
    return () => { live = false; };
  }, [typesFor]);
  const me = connections?.find(connection => connection.id === connectionId)?.account?.displayName ?? null;
  const ready = connectionId !== undefined && cloudId !== undefined && project !== '' && type !== '' && title.trim() !== '' && !busy;
  const create = async () => {
    if (!ready) return;
    setBusy(true);
    setError(null);
    try {
      onCreated(await window.bridge.createSlackTicket(card, { destination: { connectionId, cloudId, project, typeId: type }, title: title.trim(), description,
        labels: ticketLabels(labels) }));
    }
    catch (cause) { setError(errorMessage(cause)); }
    finally { setBusy(false); }
  };
  return (
    <form className="slack-task slack-ticket" aria-label="New Jira ticket, not created yet" onSubmit={event => { event.preventDefault(); void create(); }}>
      <div className="slack-task__row">
        <SourceIcon source="jira" size={16} />
        <span className="slack-task__title slack-ticket__name">New Jira ticket</span>
        <span className="slack-cap">Draft from the answer · not created until you click Create</span>
      </div>
      <div className="slack-ticket__fields" role="group" aria-label="Ticket fields">
        {connections !== null && connections.flatMap(connection => connection.sites).length > 1 && (
          <label className="slack-ticket__field"><span className="slack-cap">Site</span>
            <select value={site} disabled={busy} onChange={event => { setSite(event.target.value); setTypes([]); setType(''); setTypesFor(`${event.target.value} ${project}`); }}>
              {connections.flatMap(connection => connection.sites.map(each => <option key={`${connection.id}/${each.id}`} value={`${connection.id}/${each.id}`}>{each.name}</option>))}
            </select>
          </label>
        )}
        <label className="slack-ticket__field"><span className="slack-cap">Project</span>
          <input value={project} disabled={busy} placeholder="ENG" size={8} onChange={event => { setProject(event.target.value.toUpperCase()); setTypes([]); setType(''); }}
            onBlur={() => setTypesFor(`${site} ${project}`)} />
        </label>
        <label className="slack-ticket__field"><span className="slack-cap">Type</span>
          <select value={type} disabled={busy || types.length === 0} onChange={event => setType(event.target.value)}>
            {types.length === 0 && <option value="">{project === '' ? 'Name the project' : 'Reading types…'}</option>}
            {types.map(each => <option key={each.id} value={each.id}>{each.name}</option>)}
          </select>
        </label>
        <label className="slack-ticket__field is-wide"><span className="slack-cap">Labels</span>
          <input value={labels} disabled={busy} placeholder="hive, s3" onChange={event => setLabels(event.target.value)} />
        </label>
        {me !== null && <span className="slack-cap slack-ticket__me" title="The ticket is assigned to you">Assigned to {me}</span>}
      </div>
      <label className="slack-ticket__text"><span className="slack-cap">Title</span>
        <textarea id={`${id}-title`} rows={1} value={title} disabled={busy} maxLength={255} onChange={event => setTitle(event.target.value.replace(/\n/g, ' '))} />
      </label>
      <label className="slack-ticket__text"><span className="slack-cap">Description</span>
        <textarea id={`${id}-description`} rows={10} value={description} disabled={busy} onChange={event => setDescription(event.target.value)} />
      </label>
      <span className="slack-cap">Links the Slack thread and the investigation task at the end</span>
      {error !== null && <p className="slack-reply-note is-error" role="alert">{error}</p>}
      <div className="slack-task__actions">
        <Button variant="outline" size="sm" type="submit" className="upfront-button" disabled={!ready}>
          {busy ? <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span> : <SourceIcon source="jira" size={14} />}
          {busy ? 'Creating' : 'Create in Jira'}
        </Button>
        <Button variant="ghost" size="sm" type="button" className="upfront-button" disabled={busy} onClick={onDiscard}>Discard</Button>
        <span className="upfront__spacer" />
        <span className="slack-cap">Creates it as you</span>
      </div>
    </form>
  );
}

/** The ticket the user created from the answer, with Fix it, which starts its development as any ticket's Start does. */
export function SlackTicketRow({ ticket, warning }: { ticket: SlackTicketDto; warning: string | null }) {
  return (
    <div className="slack-ticket-row">
      <span className="slack-ticket-row__key"><SourceIcon source="jira" size={14} />{ticket.key}</span>
      <span className="slack-ticket-row__title">{ticket.title}</span>
      <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Starts a task that fixes it, as the ticket's Start does"
        onClick={() => zoomReference({ kind: 'jira', connectionId: ticket.connectionId, cloudId: ticket.cloudId, issueId: ticket.issueId, start: true })}>
        <Play size={14} aria-hidden="true" />Fix it
      </Button>
      {warning !== null && <p className="slack-reply-note">{warning}</p>}
    </div>
  );
}
