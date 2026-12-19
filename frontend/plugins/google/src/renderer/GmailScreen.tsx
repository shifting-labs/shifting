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
import { Button, Skeleton } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import {
  Archive, Check, ChevronDown, Download, Ellipsis, EyeOff, File, FileImage, Forward, Inbox, Mail, MailPlus, Paperclip, PenLine, RefreshCw, Reply, ReplyAll, Search,
  Settings, Sparkle, Star, SquareArrowOutUpRight, X,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { OPENABLE_ATTACHMENT, type GoogleAccount, type GoogleAttachment, type GoogleMailPage, type GoogleMailSummary, type GoogleMessage } from '../contracts';
import { errorText } from './EventLayer';
import { useGoogleHost } from './host';
import MailComposer, { MailReply, type SendState } from './MailComposer';
import MailHtml, { cleanMail } from './MailHtml';
import { display, draftFor, FILTERS, fileSize, fullTime, gmailLink, listTime, searchQuery, sentBody, type Draft, type DraftKind, type MailFilter } from './mailFormat';
import PersonMark, { SenderMark } from './PersonMark';
import { useGoogle } from './useGoogle';

// Mail stays in memory while Shifting runs, so coming back shows the last page at once and reads it again quietly.
const pages = new Map<string, GoogleMailPage>();
// An opened email keeps its body, which Gmail never changes, so opening it again needs no read; its star and unread come from the list row.
// ponytail: the 50 latest, oldest dropped first; an LRU if people reopen old mail often.
const opened = new Map<string, GoogleMessage>();
const KEPT = 50;
let rememberedProfile: string | null = null;

type Sent = { threadId: string; text: string; to: string };

export default function GmailScreen() {
  const host = useGoogleHost();
  const { bridge } = host;
  const { status } = useGoogle(bridge);
  const accounts = useMemo(() => status?.accounts ?? [], [status]);
  const [profile, setProfile] = useState<string | null>(rememberedProfile);
  const account: GoogleAccount | null = accounts.find(item => item.profile === profile) ?? accounts[0] ?? null;
  const [filter, setFilter] = useState<MailFilter>('Inbox');
  const [typed, setTyped] = useState('');
  const [query, setQuery] = useState('');
  const key = account ? `${account.profile}\n${searchQuery(filter, query)}` : '';
  const [page, setPage] = useState<GoogleMailPage | null>(() => pages.get(key) ?? null);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState<string | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [message, setMessage] = useState<GoogleMessage | null>(null);
  const [readError, setReadError] = useState<string | null>(null);
  const [images, setImages] = useState<Set<string>>(() => new Set());
  const [quoted, setQuoted] = useState(false);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [send, setSend] = useState<SendState>({ state: 'editing' });
  const [sent, setSent] = useState<Sent[]>([]);
  const [menu, setMenu] = useState(false);
  const menuRef = usePopoverDismiss(useCallback(() => setMenu(false), []), true, menu);
  const generation = useRef(0);
  const reading = useRef('');

  const load = useCallback(async (user: boolean, pageToken = '') => {
    if (!account) return;
    const current = ++generation.current;
    const cacheKey = key;
    setLoading(true);
    if (user) setListError(null);
    try {
      const next = await bridge.searchGoogleMail(account.profile, searchQuery(filter, query), pageToken);
      if (current !== generation.current) return;
      const merged = pageToken ? { mail: [...(pages.get(cacheKey)?.mail ?? []), ...next.mail], nextPageToken: next.nextPageToken } : next;
      pages.set(cacheKey, merged);
      setPage(merged);
      setListError(null);
    } catch (cause) {
      // Only a load the user started, or one with nothing on screen, says it failed; a quiet refresh keeps what is there.
      if (current === generation.current && (user || !pages.has(cacheKey))) setListError(errorText(cause, 'Gmail could not be read.'));
    } finally {
      if (current === generation.current) setLoading(false);
    }
  }, [account, bridge, filter, key, query]);

  useEffect(() => {
    setPage(pages.get(key) ?? null);
    setListError(null);
    void load(false);
  }, [key]); // eslint-disable-line react-hooks/exhaustive-deps -- reload when the account or the search changes

  const patch = (id: string, change: Partial<GoogleMailSummary>) => {
    const apply = (value: GoogleMailPage | null) => value && { ...value, mail: value.mail.map(row => row.id === id ? { ...row, ...change } : row) };
    setPage(value => { const next = apply(value); if (next) pages.set(key, next); return next; });
  };

  const open = async (id: string) => {
    if (!account) return;
    const cacheKey = `${account.profile}\n${id}`;
    const row = page?.mail.find(item => item.id === id);
    const kept = opened.get(cacheKey);
    reading.current = id;
    setSelected(id); setReadError(null); setQuoted(false); setDraft(null); setSend({ state: 'editing' });
    // An unread row is read again: that read is what marks it read in Gmail.
    if (kept && !row?.unread) { setMessage(row ? { ...kept, starred: row.starred } : kept); return; }
    setMessage(null);
    try {
      const read = await bridge.openGoogleMail(account.profile, id);
      opened.set(cacheKey, read);
      if (opened.size > KEPT) opened.delete(opened.keys().next().value ?? '');
      patch(id, { unread: false });
      if (reading.current === id) setMessage(read);
    } catch (cause) {
      if (reading.current === id) setReadError(errorText(cause, 'The message could not be read.'));
    }
  };

  const act = async (run: () => Promise<void>, undo: () => void) => {
    try { await run(); } catch (cause) { undo(); setListError(errorText(cause, 'Gmail did not take that change.')); }
  };
  const star = (row: GoogleMailSummary) => {
    if (!account) return;
    patch(row.id, { starred: !row.starred });
    if (message?.id === row.id) setMessage({ ...message, starred: !row.starred });
    void act(() => bridge.starGoogleMail(account.profile, row.id, !row.starred), () => patch(row.id, { starred: row.starred }));
  };
  const archive = (id: string) => {
    if (!account || !page) return;
    const before = page;
    const next = { ...page, mail: page.mail.filter(row => row.id !== id) };
    pages.set(key, next); setPage(next); setSelected(null); setMessage(null);
    void act(() => bridge.archiveGoogleMail(account.profile, id), () => { pages.set(key, before); setPage(before); });
  };
  const markUnread = (id: string) => {
    if (!account) return;
    patch(id, { unread: true }); setSelected(null); setMessage(null);
    void act(() => bridge.markGoogleMailUnread(account.profile, id), () => patch(id, { unread: false }));
  };

  // A reply is written under its message; a new or forwarded one, and the review of any, takes the pane.
  const replying = send.state === 'editing' && (draft?.kind === 'reply' || draft?.kind === 'replyAll') && draft.source?.id === message?.id;
  const compose = (kind: DraftKind) => {
    if (!account) return;
    setDraft(draftFor(kind, kind === 'new' ? null : message, account.email));
    setSend({ state: 'editing' });
  };
  const submit = async () => {
    if (!account || !draft) return;
    setSend({ state: 'sending' });
    try {
      await bridge.sendGoogleMail(account.profile, {
        to: draft.to, cc: draft.cc, subject: draft.subject, body: sentBody(draft),
        inReplyTo: draft.kind === 'reply' || draft.kind === 'replyAll' ? draft.source?.id ?? null : null,
        forwarding: draft.kind === 'forward' ? draft.source?.id ?? null : null,
      });
      setSent(list => [...list, { threadId: draft.source?.threadId ?? '', text: draft.body.trim().split('\n')[0], to: draft.to.join(', ') }]);
      setDraft(null); setSend({ state: 'editing' });
    } catch (cause) {
      setSend({ state: 'failed', reason: errorText(cause, 'Gmail did not send it.') });
    }
  };

  const search = (event: FormEvent) => { event.preventDefault(); setQuery(typed); };
  const clear = () => { setTyped(''); setQuery(''); };
  const choose = (next: GoogleAccount) => {
    rememberedProfile = next.profile; setProfile(next.profile); setMenu(false); setSelected(null); setMessage(null); setDraft(null);
  };

  if (status !== null && account === null) {
    return <main className="gw-page" aria-label="Gmail"><div className="gw-empty gw-center">
      <span className="gw-tile"><Mail aria-hidden="true" /></span><p>No Google account is signed in.</p>
      <a className="gw-link" href={host.settingsUrl}>Open Google Workspace settings</a>
    </div></main>;
  }

  const rows = page?.mail ?? [];
  const thread = message ? rows.filter(row => row.threadId === message.threadId && row.id !== message.id)
    .sort((a, b) => (a.date ?? '').localeCompare(b.date ?? '')) : [];
  const threadSent = message ? sent.filter(item => item.threadId === message.threadId) : [];
  const lastSent = sent.at(-1);
  const clean = message?.html ? cleanMail(message.html) : null;
  const pickRow = (row: GoogleMailSummary) => { void open(row.id); };

  return <main className="gw-page" aria-label="Gmail">
    <header className="gw-head">
      <h1>Gmail</h1>
      {host.StarButton && account && <host.StarButton account={account.name || account.email} />}
      {accounts.length > 1 && account && <div className="gw-switch">
        <Button variant="ghost" size="sm" type="button" className="gw-switch-btn" aria-haspopup="menu" aria-expanded={menu} onClick={() => setMenu(value => !value)}>
          <PersonMark size={24} /><span className="gw-cut">{account.email}</span><ChevronDown aria-hidden="true" className="gw-muted" />
        </Button>
        {menu && <div ref={menuRef} className="gw-menu" role="menu" aria-label="Accounts">
          {accounts.map(item => <button type="button" role="menuitemradio" aria-checked={item.profile === account.profile} className="gw-mi gw-mi-tall" key={item.profile}
            onClick={() => choose(item)}>
            <PersonMark size={32} /><span className="gw-mi-text"><span className="gw-cut">{item.name || item.email}</span><span className="gw-cap gw-cut">{item.email}</span></span>
            {item.profile === account.profile && <Check aria-hidden="true" />}
          </button>)}
          <div className="gw-msep" />
          <a className="gw-mi" role="menuitem" href={host.settingsUrl} onClick={() => setMenu(false)}><Settings aria-hidden="true" />Google Workspace settings</a>
        </div>}
      </div>}
      <span className="gw-grow" />
      <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Refresh" title="Refresh" disabled={loading} onClick={() => { void load(true); }}>
        <RefreshCw aria-hidden="true" className={loading ? 'gw-spin' : ''} />
      </Button>
      <Button size="sm" type="button" onClick={() => { setSelected(null); setMessage(null); compose('new'); }}><PenLine aria-hidden="true" />Compose</Button>
    </header>

    <div className="gw-toolbar">
      <form className="gw-search" role="search" onSubmit={search}>
        <Search aria-hidden="true" />
        <input aria-label="Search mail" placeholder="Search mail" value={typed} className={query ? 'is-query' : ''} onChange={event => setTyped(event.target.value)} />
        {typed && <button type="button" className="gw-clear" aria-label="Clear search" onClick={clear}><X aria-hidden="true" /></button>}
      </form>
      <div className="gw-seg" role="group" aria-label="Show">
        {FILTERS.map(item => <button type="button" key={item.label} aria-pressed={filter === item.label} onClick={() => setFilter(item.label)}>{item.label}</button>)}
      </div>
    </div>

    <div className="gw-panes">
      <section className="gw-list" aria-label="Messages" aria-busy={loading}>
        {listError && <div className="gw-list-error" role="alert"><span className="gw-wrap">{listError}</span>
          {/ended|Reconnect/.test(listError) ? <a className="gw-link" href={host.settingsUrl}>Settings</a>
            : <button type="button" className="gw-link" onClick={() => { void load(true); }}>Try again</button>}</div>}
        {page === null && !listError && <div aria-hidden="true">
          {[40, 55, 35, 50, 45, 30, 50].map((width, index) => <div className="gw-row gw-row-skel" key={index}>
            <Skeleton className="gw-skel-ph" /><Skeleton style={{ width: `${width}%`, height: 14 }} /><Skeleton style={{ width: `${90 - width / 2}%`, height: 14 }} />
            <Skeleton style={{ width: '90%', height: 12 }} />
          </div>)}
        </div>}
        {page !== null && rows.length === 0 && <div className="gw-empty">
          <span className="gw-tile is-lg">{query ? <Search aria-hidden="true" /> : <Inbox aria-hidden="true" />}</span>
          <p>{query ? 'No mail matches' : `Nothing in ${filter}`}</p>
          {query && <><p className="gw-cap gw-mono gw-wrap">{query}</p><Button variant="outline" size="sm" type="button" onClick={clear}>Clear search</Button></>}
        </div>}
        {rows.length > 0 && <ul className="gw-rows">
          {rows.map(row => <li className={`gw-row${row.id === selected ? ' is-on' : ''}`} key={row.id}>
            <button type="button" className="gw-hit" aria-label={`${display(row.from)}, ${row.subject || '(no subject)'}${row.unread ? ', unread' : ''}`}
              aria-current={row.id === selected ? 'true' : undefined} onClick={() => pickRow(row)} />
            <SenderMark email={row.from.email} size={32} />
            <span className="gw-line">{row.unread && <span className="gw-udot" title="Unread" />}
              <span className={`gw-cut gw-grow${row.unread ? ' is-unread' : ''}`}>{display(row.from)}</span>
              <span className="gw-cap" title={fullTime(row.date)}>{listTime(row.date)}</span></span>
            <span className="gw-line"><span className={`gw-cut gw-grow${row.unread ? ' is-unread' : ''}`}>{row.subject || '(no subject)'}</span>
              {row.attachments && <Paperclip className="gw-icon-14 gw-muted" role="img" aria-label="Has attachments" />}
              <button type="button" className="gw-star gw-on-top" aria-label={row.starred ? 'Unstar' : 'Star'} aria-pressed={row.starred} onClick={() => star(row)}>
                <Star aria-hidden="true" className={row.starred ? 'is-starred' : ''} />
              </button></span>
            <span className="gw-cut gw-snippet">{row.snippet}</span>
          </li>)}
        </ul>}
        {page?.nextPageToken && <div className="gw-next"><Button variant="outline" size="sm" type="button" disabled={loading}
          onClick={() => { void load(true, page.nextPageToken ?? ''); }}>Next page</Button></div>}
      </section>

      <section className="gw-reader" aria-label="Message">
        {draft && account && !replying ? <MailComposer draft={draft} from={account.email} send={send} onChange={setDraft} onReview={() => setSend({ state: 'review' })}
          onEdit={() => setSend({ state: 'editing' })} onSend={() => { void submit(); }} onDiscard={() => { setDraft(null); setSend({ state: 'editing' }); }} />
          : selected === null ? <div className="gw-empty gw-center gw-muted">
            {lastSent && lastSent.threadId === '' ? <><Check aria-hidden="true" className="gw-good" /><p className="gw-sm">Sent to {lastSent.to}</p></>
              : <><Mail aria-hidden="true" /><p className="gw-sm">No message open</p></>}
          </div>
          : readError ? <div className="gw-empty gw-center"><p className="gw-wrap">{readError}</p>
            <Button variant="outline" size="sm" type="button" onClick={() => { void open(selected); }}>Try again</Button></div>
          : message === null ? <div className="gw-read-skel" aria-busy="true"><Skeleton style={{ width: '60%', height: 24 }} /><Skeleton style={{ width: '40%', height: 16 }} />
            <Skeleton style={{ width: '100%', height: 160 }} /></div>
          : <>
            <div className="gw-actions">
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Reply" title="Reply" onClick={() => compose('reply')}><Reply aria-hidden="true" /></Button>
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Reply all" title="Reply all" onClick={() => compose('replyAll')}><ReplyAll aria-hidden="true" /></Button>
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Forward" title="Forward" onClick={() => compose('forward')}><Forward aria-hidden="true" /></Button>
              <span className="gw-vrule" />
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Archive" title="Archive" onClick={() => archive(message.id)}><Archive aria-hidden="true" /></Button>
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Mark unread" title="Mark unread" onClick={() => markUnread(message.id)}><MailPlus aria-hidden="true" /></Button>
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label={message.starred ? 'Unstar' : 'Star'} title={message.starred ? 'Unstar' : 'Star'}
                aria-pressed={message.starred} onClick={() => { const row = rows.find(item => item.id === message.id); if (row) star(row); else setMessage({ ...message, starred: !message.starred }); }}>
                <Star aria-hidden="true" className={message.starred ? 'is-starred' : ''} /></Button>
              <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Open in Gmail" title="Open in Gmail"
                onClick={() => { if (account) void host.openExternal(gmailLink(account.email, message.threadId || message.id)); }}><SquareArrowOutUpRight aria-hidden="true" /></Button>
              <span className="gw-grow" />
              {host.askAbout && <Button variant="outline" size="sm" type="button" aria-disabled={host.askBlocked !== undefined}
                className={host.askBlocked ? 'gw-blocked' : ''} title={host.askBlocked ?? 'Start a task with your default agent, with Google Workspace picked and this email named'}
                onClick={() => !host.askBlocked && host.askAbout?.({ kind: 'mail', profile: account?.profile ?? '', id: message.id, title: message.subject, detail: `from ${display(message.from)}, ${fullTime(message.date)}` })}>
                <Sparkle aria-hidden="true" className="gw-ai" />Ask about this</Button>}
            </div>
            <div className="gw-read">
              <h2 className="gw-subject">{message.subject || '(no subject)'}</h2>
              {thread.length > 0 && <Thread rows={thread} onOpen={pickRow} />}
              <div className="gw-sender">
                <SenderMark email={message.from.email} size={36} />
                <div className="gw-grow gw-min">
                  <div className="gw-line"><span className="gw-cut">{display(message.from)}</span>{message.from.name && <span className="gw-cut gw-muted gw-sm">{message.from.email}</span>}</div>
                  <Recipients message={message} me={account?.email ?? ''} />
                </div>
                <span className="gw-cap" title={fullTime(message.date)}>{listTime(message.date)}</span>
              </div>
              {clean ? <>
                {clean.remoteImages && !images.has(message.id) && <div className="gw-images gw-muted gw-sm"><EyeOff aria-hidden="true" />Images are off for this sender
                  <button type="button" className="gw-link" onClick={() => setImages(value => new Set(value).add(message.id))}>Show images</button></div>}
                <MailHtml body={clean.body} images={images.has(message.id)} quoted={quoted} />
                {clean.quotes && <QuoteToggle open={quoted} onToggle={() => setQuoted(value => !value)} />}
              </> : <>
                <div className="gw-text">{message.text}</div>
                {message.quoted && <QuoteToggle open={quoted} onToggle={() => setQuoted(value => !value)} />}
                {message.quoted && quoted && <div className="gw-quote gw-text">{message.quoted}</div>}
              </>}
              {message.attachments.length > 0 && account && <Attachments files={message.attachments} profile={account.profile} messageId={message.id} />}
              {threadSent.map((item, index) => <div className="gw-thread-row is-sent" key={index}>
                <PersonMark size={24} /><span className="gw-cut">me</span><span className="gw-cut gw-muted">{item.text}</span>
                <span className="gw-cap" title={`Sent to ${item.to}`}><Check aria-hidden="true" className="gw-good" />Just now</span>
              </div>)}
            </div>
            {draft && account && <MailReply draft={draft} from={account.email} onChange={setDraft} onReview={() => setSend({ state: 'review' })} onDiscard={() => setDraft(null)} />}
          </>}
      </section>
    </div>
  </main>;
}

function Thread({ rows, onOpen }: { rows: GoogleMailSummary[]; onOpen: (row: GoogleMailSummary) => void }) {
  const [all, setAll] = useState(false);
  const shown = all || rows.length <= 2 ? rows : [rows[0], rows[rows.length - 1]];
  const row = (item: GoogleMailSummary) => <button type="button" className="gw-thread-row" key={item.id} onClick={() => onOpen(item)}>
    <SenderMark email={item.from.email} size={24} /><span className="gw-cut">{display(item.from)}</span><span className="gw-cut gw-muted">{item.snippet}</span>
    <span className="gw-cap">{listTime(item.date)}</span></button>;
  return <div className="gw-thread">
    {row(shown[0])}
    {!all && rows.length > 2 && <button type="button" className="gw-fold gw-thread-fold" aria-expanded={false} onClick={() => setAll(true)}>
      <span className="gw-num">{rows.length - 2}</span><span className="gw-muted">earlier messages</span></button>}
    {shown.slice(1).map(row)}
  </div>;
}

function Recipients({ message, me }: { message: GoogleMessage; me: string }) {
  const [open, setOpen] = useState(false);
  const name = (email: string, label: string) => email.toLowerCase() === me.toLowerCase() ? 'me' : label;
  const short = [...message.to, ...message.cc].map(address => name(address.email, address.email)).join(', ');
  return <>
    <button type="button" className="gw-recipients gw-muted gw-sm" aria-expanded={open} onClick={() => setOpen(value => !value)}>
      <span className="gw-cut">to {short || 'undisclosed recipients'}</span><ChevronDown aria-hidden="true" />
    </button>
    {open && <dl className="gw-details gw-sm">
      <dt>To</dt><dd>{message.to.map(address => address.name ? `${address.name} <${address.email}>` : address.email).join(', ') || '—'}</dd>
      {message.cc.length > 0 && <><dt>Cc</dt><dd>{message.cc.map(address => address.name ? `${address.name} <${address.email}>` : address.email).join(', ')}</dd></>}
      <dt>Date</dt><dd>{fullTime(message.date)}</dd>
    </dl>}
  </>;
}

function QuoteToggle({ open, onToggle }: { open: boolean; onToggle: () => void }) {
  return <button type="button" className="gw-dots" aria-label={open ? 'Hide quoted text' : 'Show quoted text'} title={open ? 'Hide quoted text' : 'Show quoted text'}
    aria-expanded={open} onClick={onToggle}><Ellipsis aria-hidden="true" /></button>;
}

function Attachments({ files, profile, messageId }: { files: GoogleAttachment[]; profile: string; messageId: string }) {
  const { bridge } = useGoogleHost();
  const [error, setError] = useState<string | null>(null);
  const run = (action: () => Promise<unknown>) => { setError(null); action().catch(cause => setError(errorText(cause, 'The attachment could not be opened.'))); };
  return <div className="gw-files">
    <span className="gw-cap">{files.length === 1 ? '1 attachment' : `${files.length} attachments`}</span>
    <div className="gw-file-list">
      {files.map(file => <div className="gw-file" key={file.id}>
        <span className={`gw-tile ${file.type === 'application/pdf' ? 'is-bad' : file.type.startsWith('image/') ? 'is-info' : ''}`}>
          {file.type.startsWith('image/') ? <FileImage aria-hidden="true" /> : <File aria-hidden="true" />}</span>
        <span className="gw-file-text"><span className="gw-cut" title={file.name}>{file.name}</span><span className="gw-cap">{fileSize(file.size)}</span></span>
        {OPENABLE_ATTACHMENT.test(file.name) && <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label={`Open ${file.name}`} title="Open"
          onClick={() => run(() => bridge.openGoogleAttachment(profile, messageId, file.id))}><SquareArrowOutUpRight aria-hidden="true" /></Button>}
        <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label={`Save ${file.name}`} title="Save"
          onClick={() => run(() => bridge.saveGoogleAttachment(profile, messageId, file.id))}><Download aria-hidden="true" /></Button>
      </div>)}
    </div>
    {error && <p className="gw-sm gw-bad" role="alert">{error}</p>}
  </div>;
}
