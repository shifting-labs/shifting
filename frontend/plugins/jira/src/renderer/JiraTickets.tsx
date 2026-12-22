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
import { Fragment, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { ChevronDown, ExternalLink, RefreshCw, TriangleAlert } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import CopyLinkButton from '@shifting/ui/CopyLinkButton';
import { anyJiraConnected, jiraAccountLabel, jiraIssueLocation, jiraSiteDomain, notifyJiraChanged, type JiraConnection, type JiraIssue, type JiraIssueDetail, type JiraStatus } from '../contracts';
import { useJiraHost } from './host';
import JiraIcon from './JiraIcon';
import { JiraAvatar, JiraPriority, JiraStatusMenu, MenuItem, Popover, message, useJiraComments, useJiraTicket, type JiraMutate } from './JiraScreen';
import { useJiraSignIn } from './useJiraSignIn';
import { ASSIGNMENTS, type JiraAssignment, type JiraTickets } from './useJiraTickets';
import './jira.css';

/** Which board and sprint the tickets come from, and whose they are. */
export function JiraScopeBar({ tickets }: { tickets: JiraTickets }) {
  const host = useJiraHost();
  const [menu, setMenu] = useState<'where' | 'who' | null>(null);
  const close = useCallback(() => setMenu(null), []);
  const { connections, connection, site, boards, sprints, board, sprint, assignment, fetchedAt, loading } = tickets;
  if (connection === null || site === null) return null;
  const sites = (connections ?? []).flatMap(each => each.sites.map(value => ({ connection: each, site: value, key: `${each.id}/${value.id}` })));
  // The picked sprint shows even when its board no longer lists it.
  const choices = sprint === null || sprints.some(value => value.id === sprint.id) ? sprints : [sprint, ...sprints];
  const show = (next: 'where' | 'who') => { if (next === 'where') tickets.wantSprints(); setMenu(now => now === next ? null : next); };
  return <div className="jira-from">
    <div className="jira-anchor">
      <button type="button" className="jira-chip-button" aria-label="Choose the board and sprint" aria-haspopup="dialog" aria-expanded={menu === 'where'} onClick={() => show('where')}>
        <span className="jira-chip-button__value">{[board?.name ?? 'All boards', ...sprint === null ? [] : [sprint.name]].join(', ')}</span><ChevronDown size={14} aria-hidden="true" /></button>
      {menu === 'where' && <Popover label="Where tickets come from" className="jira-from__menu" onClose={close}>
        {sites.length > 1 && <label>Site<select value={`${connection.id}/${site.id}`} onChange={event => { const next = sites.find(value => value.key === event.target.value); if (next !== undefined) tickets.chooseSite(next.connection.id, next.site.id); }}>
          {sites.map(value => <option key={value.key} value={value.key}>{jiraSiteDomain(value.site)} · {jiraAccountLabel(value.connection)}</option>)}</select></label>}
        <label>Board<select value={board?.id ?? ''} onChange={event => tickets.filter({ boardId: event.target.value === '' ? null : Number(event.target.value) })}>
          <option value="">All boards</option>{boards.map(value => <option key={value.id} value={value.id}>{value.name}</option>)}</select></label>
        <label>Sprint<select value={sprint?.id ?? ''} onChange={event => tickets.filter({ sprint: choices.find(value => String(value.id) === event.target.value) ?? null })}>
          <option value="">All sprints</option>{choices.map(value => <option key={value.id} value={value.id}>{value.name}{value.state === 'active' ? '' : ` (${value.state})`}</option>)}</select></label>
        {tickets.error !== null && <p className="jira-beside__error" role="alert">{tickets.error}</p>}
        <footer className="jira-from__foot"><span className="jira-muted">{loading ? 'Updating…' : fetchedAt === null ? '' : `Updated ${relativeTime(fetchedAt)}`}</span>
          <Button variant="ghost" size="icon-sm" type="button" aria-label="Refresh tickets" title="Refresh tickets" disabled={loading} onClick={() => { void tickets.reload(); }}><RefreshCw aria-hidden="true" /></Button>
          {board !== null && <Button variant="ghost" size="icon-sm" type="button" aria-label="Open the board in Jira" title="Open the board in Jira" onClick={() => { void host.openInAppBrowser(`${site.url.replace(/\/$/, '')}/secure/RapidBoard.jspa?rapidView=${board.id}`); }}><ExternalLink aria-hidden="true" /></Button>}
          <a href={host.settingsUrl}>Manage accounts</a></footer>
      </Popover>}
    </div>
    <div className="jira-anchor">
      <button type="button" className="jira-chip-button" aria-label={`Whose tickets: ${ASSIGNMENTS[assignment]}`} aria-haspopup="dialog" aria-expanded={menu === 'who'} onClick={() => show('who')}><span className="jira-chip-button__value">{ASSIGNMENTS[assignment]}</span><ChevronDown size={14} aria-hidden="true" /></button>
      {menu === 'who' && <Popover label="Whose tickets" className="jira-from__who" onClose={close}>
        {(Object.keys(ASSIGNMENTS) as JiraAssignment[]).map(value => <MenuItem key={value} selected={assignment === value} onPick={() => { close(); tickets.filter({ assignment: value }); }}>{ASSIGNMENTS[value]}</MenuItem>)}
      </Popover>}
    </div>
  </div>;
}

/** A listed ticket's status, which moves it from the list. A move Jira refuses goes back, and says why. */
export function JiraTicketStatus({ issue, disabled, onChanged, onRefused }: { issue: JiraIssue; disabled: boolean; onChanged: (detail: JiraIssueDetail) => void; onRefused: (reason: string | null) => void }) {
  const host = useJiraHost();
  const [open, setOpen] = useState(false);
  const [detail, setDetail] = useState<JiraIssueDetail | null>(null);
  const [next, setNext] = useState<JiraStatus | null>(null);
  const location = jiraIssueLocation(issue);
  const show = (wanted: boolean) => {
    setOpen(wanted);
    if (!wanted) return;
    setDetail(null);
    // Jira names the moves it allows right now; a saved ticket's may be gone.
    void host.bridge.getJiraIssue(location, true).then(setDetail, (cause: unknown) => { setOpen(false); onRefused(message(cause)); });
  };
  return <JiraStatusMenu issue={next === null ? issue : { ...issue, status: next }} detail={detail} open={open} busy={next !== null} disabled={disabled} onOpen={show}
    onMove={(transition, fields, version) => {
      setNext(transition.to);
      onRefused(null);
      void host.bridge.transitionJiraIssue(location, transition.id, fields, version).then(onChanged, (cause: unknown) => onRefused(`Jira said no: ${message(cause)}`)).finally(() => setNext(null));
    }} />;
}

/**
 * A ticket beside the list: its status, what it says, its work, its fields and its comments. Everything else about it opens whole.
 *
 * @param tickets the scope it was picked from, which lets it move between the board's sprints; null where no board is chosen
 * @param answering changes with each Reply clicked in its row, which puts the caret in the comment box
 */
export function JiraTicketPanel({ issue, tickets, action, answering, children, onChanged }: {
  issue: JiraIssue; tickets: JiraTickets | null; action: ReactNode; answering: number; children: ReactNode; onChanged: (detail: JiraIssueDetail, refresh?: boolean) => void;
}) {
  const host = useJiraHost();
  const { Markdown: MarkdownBody } = host;
  const location = useMemo(() => ({ connectionId: issue.connectionId, cloudId: issue.cloudId, issueId: issue.id }), [issue.connectionId, issue.cloudId, issue.id]);
  const [open, setOpen] = useState(false);
  const { detail, error, setError, busy, loading, mutate: change } = useJiraTicket(location, open, onChanged);
  const mutate: JiraMutate = (act, success) => change(act, success);
  const signedOut = tickets !== null && tickets.connection?.state !== 'connected';
  const box = useRef<HTMLTextAreaElement>(null);
  const comments = useJiraComments({ detail, location, busy, disabled: signedOut, mutate, onError: setError, inputRef: box });
  const ready = detail !== null;
  useEffect(() => { if (answering > 0 && ready) { box.current?.focus(); box.current?.scrollIntoView({ block: 'nearest' }); } }, [answering, ready]);
  const shown = detail?.issue ?? issue;
  const board = tickets?.board ?? null;
  const listed = tickets?.issues.some(each => each.id === issue.id) === true;
  const sprints = (tickets?.sprints ?? []).filter(value => value.state !== 'closed');
  const sprint = listed ? tickets?.sprint ?? null : null;
  return <div className="jira-beside">
    <div className="jira-beside__bar">
      <JiraStatusMenu className="is-boxed" issue={shown} detail={detail} open={open} busy={busy} disabled={signedOut || loading || detail === null || detail.transitions.length === 0} onOpen={setOpen}
        onMove={(transition, fields, version) => { void mutate(() => host.bridge.transitionJiraIssue(location, transition.id, fields, version)); }} />
      {action}
    </div>
    {error !== null && <p className="jira-beside__error" role="alert">{error}</p>}
    {shown.body.trim() !== '' && <div className="jira-beside__body"><MarkdownBody body={shown.body} /></div>}
    {children}
    <section className="jira-beside__part" aria-label="Fields"><div className="jira-beside__fields">
      <span className="jira-muted">Assignee</span><span className="jira-fields__person"><JiraAvatar person={shown.assignee} />{shown.assignee?.displayName ?? 'No one'}</span>
      {detail?.peopleFields.map(field => <Fragment key={field.id}><span className="jira-muted">{field.name}</span><span className="jira-fields__people">{field.people.map(person => <span className="jira-fields__person" key={person.accountId}><JiraAvatar person={person} />{person.displayName}</span>)}</span></Fragment>)}
      {shown.priority !== null && <><span className="jira-muted">Priority</span><JiraPriority priority={shown.priority} detailed /></>}
      {board !== null && detail !== null && <><span className="jira-muted">Sprint</span>
        <select aria-label="Sprint" value={sprint?.id ?? ''} disabled={busy || signedOut} onChange={event => {
          const to = event.target.value === 'backlog' ? null : Number(event.target.value);
          void mutate(() => host.bridge.moveJiraIssue(location, to, board.id, shown.updatedAt));
        }}>
          {sprint === null && <option value="" disabled>Move to…</option>}
          {sprint !== null && !sprints.some(value => value.id === sprint.id) && <option value={sprint.id}>{sprint.name}</option>}
          {sprints.map(value => <option key={value.id} value={value.id}>{value.name}</option>)}<option value="backlog">Backlog</option></select></>}
    </div></section>
    {detail === null ? loading && <p className="jira-muted" role="status">Loading…</p> : <div className="jira-beside__part">{comments}</div>}
  </div>;
}

/** Jira before it can list anything: not connected, or waiting for the browser to finish the sign-in. Null once an account has tickets to show. */
export function JiraConnect({ connections, onHide }: { connections: JiraConnection[]; onHide: () => void }) {
  const host = useJiraHost();
  const [started, setStarted] = useState<JiraConnection | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const pending = connections.find(value => value.state === 'pending') ?? started;
  const changed = useCallback((value: JiraConnection) => { setStarted(value.state === 'pending' ? value : null); if (value.state !== 'pending') notifyJiraChanged(); }, []);
  const signIn = useJiraSignIn(pending, changed);
  const attempt = async (act: () => Promise<void>) => {
    setBusy(true); setError(null);
    try { await act(); }
    catch (cause) { setError(message(cause)); }
    finally { setBusy(false); }
  };
  const connect = () => attempt(async () => {
    // Without a browser sign-in set up, Settings has the token form.
    if (!(await host.bridge.getJiraConfig()).configured) { window.location.hash = host.settingsUrl; return; }
    const value = await host.bridge.connectJira();
    setStarted(value);
    if (value.authorizationUrl !== null) await host.openExternal(value.authorizationUrl);
  });
  const said = error ?? signIn.error ?? pending?.error ?? null;
  return <div className="jira-start">
    <span className="jira-start__mark"><JiraIcon size={20} /></span>
    {pending === null ? <><h2>See your Jira tickets here</h2>
      <p>Tickets assigned to you join your pull requests in one list, and you can start a task from any of them. Nothing changes in Jira until you press a button.</p>
      <div><Button type="button" disabled={busy} aria-busy={busy || undefined} onClick={() => { void connect(); }}>Connect Jira</Button>
        <Button variant="outline" type="button" onClick={() => { window.location.hash = host.settingsUrl; }}>Use an API token</Button>
        <Button variant="ghost" type="button" onClick={onHide}>Hide this tab</Button></div></>
      : <><h2>Finish signing in to Jira</h2>
        <p>{signIn.paused ? 'Finish in the browser, then check here.' : 'The sign-in page is open in the browser. Your tickets show here once it is done.'}</p>
        {pending.pairingCode !== null && <p className="jira-start__code">Code <strong>{pending.pairingCode}</strong><CopyLinkButton value={pending.pairingCode} label="pairing code" /></p>}
        <div>{signIn.paused && <Button type="button" disabled={signIn.checking} onClick={() => { void signIn.check(); }}>Check now</Button>}
          {pending.authorizationUrl !== null && <Button variant="outline" type="button" onClick={() => { void host.openExternal(pending.authorizationUrl ?? ''); }}>Open the page again</Button>}
          <Button variant="ghost" type="button" disabled={busy} onClick={() => { void attempt(async () => { await host.bridge.disconnectJira(pending.id); setStarted(null); notifyJiraChanged(); }); }}>Cancel</Button></div></>}
    {said !== null && <p className="jira-beside__error" role="alert">{said}</p>}
  </div>;
}

/** Jira stopped answering for this account: the last tickets stay, and nothing can be written until it is signed in again. */
export function JiraSignedOut({ tickets }: { tickets: JiraTickets }) {
  const host = useJiraHost();
  const [started, setStarted] = useState<JiraConnection | null>(null);
  const [error, setError] = useState<string | null>(null);
  const { connection, fetchedAt } = tickets;
  const pending = started ?? (connection?.state === 'pending' ? connection : null);
  const signIn = useJiraSignIn(pending, useCallback((value: JiraConnection) => { if (value.state !== 'pending') { setStarted(null); notifyJiraChanged(); } }, []));
  if (connection === null || connection.state === 'connected') return null;
  const again = async () => {
    setError(null);
    if (connection.authType === 'api_token') { window.location.hash = host.settingsUrl; return; }
    try {
      const value = pending ?? await host.bridge.reconnectJira(connection.id);
      setStarted(value);
      if (value.authorizationUrl !== null) await host.openExternal(value.authorizationUrl);
    }
    catch (cause) { setError(message(cause)); }
  };
  const from = fetchedAt === null ? '' : ` Tickets are from ${relativeTime(fetchedAt)}.`;
  return <div className="jira-out" role="status"><TriangleAlert size={16} aria-hidden="true" />
    <span>{error ?? signIn.error ?? `${pending === null ? connection.authType === 'api_token' ? 'Jira no longer takes this API token.' : 'Jira signed you out.' : 'Finish signing in to Jira in the browser.'}${from}`}</span>
    <Button variant="outline" size="sm" type="button" onClick={() => { void again(); }}>{pending !== null ? 'Open the page again' : connection.authType === 'api_token' ? 'Replace the token' : 'Sign in again'}</Button></div>;
}

/** Whether an account has a site to list tickets from, signed in or not. */
export const jiraHasTickets = (connections: JiraConnection[]): boolean => anyJiraConnected(connections) || connections.some(value => value.state !== 'pending' && value.sites.length > 0);
