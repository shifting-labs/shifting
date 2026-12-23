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
import { useContext, useEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type MouseEvent as ReactMouseEvent,
  type ReactNode } from 'react';
import { ArrowLeft, AtSign, Bot, Check, Copy, FileText, GitPullRequest, Globe, History, ListChecks, Loader, Lock, MessageSquare, Play, Plug, Power,
  Quote, Search, Settings, Sparkle, SquarePen, TriangleAlert, X } from 'lucide-react';
import { renderMarkdown } from './agents/markdown';
import { JiraIcon } from '@shifting/jira/renderer';
import { stopwatch } from '@shifting/ui/displayText';
import { AskTicket, ticketSite } from './jira/askTicket';
import { zoomReference } from './githubReference';
import { linkRefs, openAssistant, refFromHref } from './assistant/model';
import { useAssistant } from './assistant/useAssistant';
import { openTarget } from './home/TodayList';
import { settingsRoute } from './settings/routes';
import { host } from './webAddress';
import { signInAddress } from './webPageRules';
import RoleModel from './agents/RoleModel';
import Composer, { StopButton } from './Composer';
import { ContextChip } from './ContextChip';
import { DragEdge } from './DragEdge';
import type { AgendaTargetDto, AssistantAskDto, AssistantItemDto, AssistantLogLineDto, AssistantPageDto, AssistantSummaryDto, BrowserSpace, InAppBrowserTab,
  WebPageRead } from './types';

export const ASK_MIN_WIDTH = 360;
const ASK_MAX_WIDTH = 640;
const ASK_WIDTH = 400;
/** The page never gets narrower than this beside Ask; below it Ask takes the page area. */
export const PAGE_MIN_WIDTH = 480;
const WIDTH_KEY = 'shifting.browser.askWidth';
const INTRO_KEY = 'shifting.browser.askIntroduced';
const MAX_PAGES = 5;

export const clampAskWidth = (width: number) => Math.round(Math.max(ASK_MIN_WIDTH, Math.min(ASK_MAX_WIDTH, width)));

/** The width Ask was last dragged to on this Mac. */
export function readAskWidth(): number {
  try {
    const stored = Number(window.localStorage.getItem(WIDTH_KEY));
    return Number.isFinite(stored) && stored > 0 ? clampAskWidth(stored) : ASK_WIDTH;
  }
  catch { return ASK_WIDTH; }
}

function saveAskWidth(width: number) {
  try { window.localStorage.setItem(WIDTH_KEY, String(width)); }
  catch { /* the width still holds while Shifting runs */ }
}

// Each page goes on in its own conversation while Shifting runs, since another page's talk means nothing beside it;
// New starts another for the page, and history picks an earlier one.
// ponytail: a closed page's id stays until Shifting quits; one short string per page ever opened.
const pageConversations = new Map<string, string>();

/** The question being written and what it goes with, so closing Ask or leaving the browser doesn't lose it. Kept while Shifting runs. */
let unsent: { draft: string; extras: string[]; thisPage: boolean; omitTicket: boolean } | null = null;

const webPage = (tab: InAppBrowserTab) => /^https?:/i.test(tab.url) && !tab.history;
const pageName = (tab: InAppBrowserTab) => tab.name || tab.title || host(tab.url, true);

/** What a page in front sends, when it can't send its text: said before the question goes. */
function pageNote(tab: InAppBrowserTab, withText: boolean): string | null {
  if (!webPage(tab)) return null;
  if (!withText) return 'Only this page’s address goes.';
  if (signInAddress(tab.url)) return 'Sign-in pages are never read. Only the address goes.';
  if (/\.pdf(?:[?#]|$)/i.test(new URL(tab.url).pathname)) return 'Shifting can’t read the text of a PDF. Only the address goes.';
  if (tab.error) return 'This page didn’t load. Only its address goes.';
  return null;
}

function useBrowserModel(): { label: string; usable: boolean } | null {
  const [model, setModel] = useState<{ label: string; usable: boolean } | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.getModelSettings().then(settings => {
      const browser = settings.agents.find(agent => agent.type === 'BROWSER');
      if (!current || browser === undefined) return;
      const ready = settings.providers.some(provider => provider.id === browser.configId && provider.readiness === 'READY');
      setModel({ label: `${browser.modelLabel} · ${browser.label}`, usable: ready });
    }, () => {});
    return () => { current = false; };
  }, []);
  return model;
}

type Props = {
  tab: InAppBrowserTab;
  /** Every open page, for the page picker. */
  tabs: InAppBrowserTab[];
  spaces: BrowserSpace[];
  width: number;
  onWidth: (width: number) => void;
  /** Too narrow for the page beside it: Ask fills the page area and offers Back to page. */
  takeover: boolean;
  assistantOn: boolean;
  /** What the page's menu asked about, a new object each time; null when Ask opened by itself, which quotes the text selected on the page. */
  quote: { text: string } | null;
  onClose: () => void;
  /** Leaves the browser for the app, then goes on. */
  onLeave: (go: () => void) => void;
  onStartTask: (draft: string) => void;
};

/** Ask about this page: the Assistant in a column beside the page, which stays live beside it. Nothing here draws over the page. */
export default function AskColumn({ tab, tabs, spaces, width, onWidth, takeover, assistantOn, quote: asked, onClose, onLeave, onStartTask }: Props) {
  // Ask stays open from page to page, so the conversation follows the page in front rather than mounting.
  const [, setPicked] = useState(0);
  const conversation = pageConversations.get(tab.id) ?? crypto.randomUUID();
  pageConversations.set(tab.id, conversation);
  const { view: chat, conversations, error, sending, send, stop, retry } = useAssistant(true, conversation);
  const [history, setHistory] = useState(false);
  const [thisPage, setThisPage] = useState(unsent?.thisPage ?? true);
  const [extras, setExtras] = useState<string[]>(unsent?.extras ?? []);
  const [quote, setQuote] = useState<string | null>(null);
  const [draft, setDraft] = useState(unsent?.draft ?? '');
  const [picker, setPicker] = useState<{ byAt: boolean } | null>(null);
  const [highlight, setHighlight] = useState(0);
  const [intro, setIntro] = useState(() => {
    try { return window.localStorage.getItem(INTRO_KEY) === null; }
    catch { return false; }
  });
  const model = useBrowserModel();
  const input = useRef<HTMLTextAreaElement>(null);

  // Each page's selection as last read: text taken off or already sent stays off until the selection changes.
  const seen = useRef(new Map<string, string>());
  const readSelection = async (quoteIt: boolean) => {
    const text = await window.bridge.getPageSelection(tab.id).catch(() => '');
    if (text === (seen.current.get(tab.id) ?? '')) return;
    seen.current.set(tab.id, text);
    if (text && quoteIt) setQuote(text);
  };
  useEffect(() => {
    if (asked?.text) setQuote(asked.text);
    // The menu's own words win over what is selected, which a right-click can change.
    void readSelection(asked === null);
    input.current?.focus();
  }, [asked]); // eslint-disable-line react-hooks/exhaustive-deps -- once each time Ask opens or is asked, not on each page

  const choose = (id: string) => {
    pageConversations.set(tab.id, id);
    setPicked(count => count + 1);
    setHistory(false);
  };
  const fresh = () => {
    choose(crypto.randomUUID());
    input.current?.focus();
  };

  const front = webPage(tab) ? tab : null;
  const offered = useContext(AskTicket);
  const ticket = thisPage && front ? offered : null;
  const [omitTicket, setOmitTicket] = useState(unsent?.omitTicket ?? false);
  useEffect(() => { unsent = draft.trim() === '' ? null : { draft, extras, thisPage, omitTicket }; }, [draft, extras, thisPage, omitTicket]);
  const added = extras.map(id => tabs.find(each => each.id === id)).filter((each): each is InAppBrowserTab => each !== undefined && each.id !== tab.id);
  const count = (front === null ? 0 : 1) + added.length;
  const query = picker?.byAt ? draft.slice(draft.lastIndexOf('@') + 1).trim().toLowerCase() : '';
  const choices = spaces.map(space => ({
    space,
    rows: tabs.filter(each => each.spaceId === space.id && each.id !== tab.id && webPage(each)
      && (query === '' || `${pageName(each)} ${each.url}`.toLowerCase().includes(query))),
  })).filter(group => group.rows.length > 0);
  const rows = choices.flatMap(group => group.rows);
  const unavailable = (each: InAppBrowserTab) => signInAddress(each.url) || (!extras.includes(each.id) && count >= MAX_PAGES);

  const togglePage = (each: InAppBrowserTab) => {
    if (unavailable(each) && !extras.includes(each.id)) return;
    setExtras(current => current.includes(each.id) ? current.filter(id => id !== each.id) : [...current, each.id]);
    if (picker?.byAt) {
      setDraft(current => current.slice(0, current.lastIndexOf('@')));
      setPicker(null);
    }
    input.current?.focus();
  };

  const submit = async (text: string) => {
    const question = text.trim();
    if (question === '' || sending || !assistantOn) return;
    setPicker(null);
    const pages = [...(front === null ? [] : [{ id: front.id, withText: thisPage }]), ...added.map(each => ({ id: each.id, withText: true }))];
    // Read now, not when Ask opened, so the question goes with the page as it is.
    const reads = await Promise.all(pages.map(page => window.bridge.readInAppPage(page.id, page.withText).catch((): null => null)));
    const jira = omitTicket ? undefined : ticketSite(ticket, reads[0]);
    const ask: AssistantAskDto = { pages: reads.filter((read): read is WebPageRead => read !== null), ...(quote === null ? {} : { quote }),
      ...(jira && { jira }) };
    if (await send(question, [], null, ask)) {
      // Cleared here too: Ask can close before the answer to this send arrives.
      unsent = null;
      setDraft('');
      setQuote(null);
    }
  };

  const keyDown = (event: ReactKeyboardEvent<HTMLTextAreaElement>) => {
    if (picker !== null) {
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault();
        setHighlight(at => event.key === 'ArrowDown' ? (at + 1) % Math.max(rows.length, 1) : (at <= 0 ? rows.length : at) - 1);
        return;
      }
      // With nothing to add, Enter sends: what follows @ can be a person's name, and Enter never takes a page off.
      const row = rows[highlight];
      if (event.key === 'Enter' && row !== undefined && (picker.byAt || !extras.includes(row.id))) {
        event.preventDefault();
        togglePage(row);
        return;
      }
      if (event.key === 'Escape') {
        // Esc closes the picker, not the browser.
        event.preventDefault();
        setPicker(null);
        return;
      }
    }
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      void submit(draft);
    }
  };
  const change = (value: string) => {
    setDraft(value);
    // @ at the start or after a space opens the picker; its query is what follows.
    if (/(?:^|\s)@[^\s@]*$/.test(value)) {
      setHighlight(0);
      setPicker({ byAt: true });
    }
    else setPicker(null);
  };
  const columnKey = (event: ReactKeyboardEvent<HTMLElement>) => {
    if (event.metaKey && !event.shiftKey && !event.altKey && event.code === 'KeyN') {
      event.preventDefault();
      fresh();
    }
  };

  const items = chat?.items ?? [];
  const running = chat?.running ?? false;
  const summary = conversations.find(each => each.id === conversation);
  const title = history ? 'Earlier conversations' : summary?.title ?? 'Ask about this page';
  const note = front === null ? null : pageNote(front, thisPage);
  const blocked = !assistantOn ? 'off' : model?.usable === false ? 'provider' : null;
  const settings = (section: 'features' | 'models') => onLeave(() => { window.location.hash = settingsRoute(section); });

  return (
    <aside className={`ask${takeover ? ' is-takeover' : ''}`} style={takeover ? undefined : { flexBasis: width }} aria-label="Ask about this page" onKeyDown={columnKey}
      onMouseEnter={() => void readSelection(true)} onFocus={() => void readSelection(true)}>
      {!takeover && <DragEdge label="Resize Ask" className="ask-handle" width={width} min={ASK_MIN_WIDTH} max={ASK_MAX_WIDTH} onWidth={onWidth} onDone={saveAskWidth} />}
      <div className="ask-head">
        {takeover && <button type="button" className="ask-backpage" onClick={onClose}><ArrowLeft size={14} aria-hidden="true" />Back to page</button>}
        {history && <button type="button" className="ask-icon" aria-label="Back to the conversation" title="Back to the conversation" onClick={() => setHistory(false)}>
          <ArrowLeft size={16} aria-hidden="true" /></button>}
        <span className="ask-title">{!history && <Sparkle size={16} aria-hidden="true" />}<span className="ask-cut">{title}</span></span>
        {!history && blocked === null && <>
          <button type="button" className="ask-icon" aria-label="New conversation" title="New conversation (⌘N)" onClick={fresh}><SquarePen size={16} aria-hidden="true" /></button>
          <button type="button" className="ask-icon" aria-label="Earlier conversations" title="Earlier conversations" onClick={() => setHistory(true)}>
            <History size={16} aria-hidden="true" /></button>
        </>}
        <button type="button" className="ask-icon" aria-label="Close Ask" title="Close Ask (⇧⌘A)" onClick={onClose}><X size={16} aria-hidden="true" /></button>
      </div>
      {blocked !== null ? <Blocked kind={blocked} onSettings={() => settings(blocked === 'off' ? 'features' : 'models')} />
        : history ? <Earlier conversations={conversations} current={conversation} onChoose={choose} />
          : <>
            <div className="ask-body">
              <div className="ask-in">
                {intro && <Intro onDone={() => {
                  setIntro(false);
                  try { window.localStorage.setItem(INTRO_KEY, '1'); }
                  catch { /* it shows again next time */ }
                }} />}
                {items.length === 0 && !running && <Starters page={front !== null} quote={quote} onAsk={text => void submit(text)} />}
                <Talk items={items} running={running} waiting={chat?.waiting ?? []} steps={chat?.steps ?? []} log={chat?.log ?? []} conversation={conversation} tabs={tabs} onLeave={onLeave}
                  onStartTask={onStartTask} onRetry={retry} onSettings={() => settings('models')} />
                {error !== null && <p className="ask-error" role="alert">{error}</p>}
              </div>
            </div>
            <div className="ask-foot">
              {picker !== null && <div className="ask-picker" role="dialog" aria-label="Add pages">
                <div className="ask-picker__head"><span className="ask-grow">Add pages</span><span className="ask-sub">{count} of {MAX_PAGES}</span>
                  <button type="button" className="ask-x" aria-label="Close" onClick={() => setPicker(null)}><X size={14} aria-hidden="true" /></button></div>
                <div className="ask-picker__list" role="listbox" aria-label="Open pages" aria-multiselectable="true"
                  onMouseLeave={() => setHighlight(picker.byAt ? 0 : -1)}>
                  {choices.map(group => <div key={group.space.id} role="group" aria-label={`${group.space.name} pages`}>
                    {spaces.length > 1 && <div className="ask-picker__space">{group.space.name}</div>}
                    {group.rows.map(each => {
                      const chosen = extras.includes(each.id);
                      const signIn = signInAddress(each.url);
                      return <button key={each.id} type="button" role="option" aria-selected={chosen} disabled={unavailable(each) && !chosen}
                        className={`ask-picker__row${rows[highlight]?.id === each.id ? ' is-highlighted' : ''}`} onClick={() => togglePage(each)}
                        onMouseEnter={() => setHighlight(rows.indexOf(each))}>
                        <span className={`ask-box${chosen ? ' is-on' : ''}`} aria-hidden="true">{chosen && <Check size={12} />}</span>
                        <PageIcon tab={each} />
                        <span className="ask-two ask-grow"><span className="ask-cut">{pageName(each)}</span>
                          <span className="ask-sub ask-cut">{signIn ? 'Sign-in pages are never read' : host(each.url, true)}</span></span>
                      </button>;
                    })}
                  </div>)}
                  {rows.length === 0 && <p className="ask-sub ask-picker__none">{query ? `No open page matches “${query}”.` : 'No other open pages.'}</p>}
                </div>
                <div className="ask-picker__foot"><span><kbd>↑</kbd> <kbd>↓</kbd> move</span><span><kbd>Enter</kbd> add</span><span><kbd>Esc</kbd> close</span></div>
              </div>}
              {quote !== null && <div className="ask-quote"><Quote size={14} aria-hidden="true" /><span className="ask-grow ask-clamp">{quote}</span>
                <button type="button" className="ask-x" aria-label="Remove the selected text" title="Remove the selected text" onClick={() => setQuote(null)}>
                  <X size={14} aria-hidden="true" /></button></div>}
              <Composer variant="thin" inputRef={input} aria-label="Your question" autoFocus value={draft} disabled={!assistantOn}
                placeholder={items.length > 0 ? 'Ask a follow-up' : front === null ? 'Ask, or type @ to add open pages' : 'Ask about this page'}
                onChange={event => change(event.target.value)} onKeyDown={keyDown} onSubmit={() => void submit(draft)} submitEnabled={draft.trim() !== '' && !sending}
                showSubmit={!running || draft.trim() !== ''} submitLabel="Send" submitTitle={running ? 'Answers after the current reply (Enter)' : 'Send (Enter)'}
                trailingActions={running && <StopButton variant="thin" label="Stop this reply" onStop={stop} />}
                add={<button type="button" className="agt-compose__chip is-icon" aria-label="Add pages" aria-expanded={picker !== null} title="Add other open pages (@)"
                  onClick={() => { setHighlight(-1); setPicker(picker === null ? { byAt: false } : null); }}><AtSign size={16} aria-hidden="true" /></button>}
                header={<>
                  {(front !== null || added.length > 0) && <div className="ctx-chips">
                    {front !== null && thisPage && <ContextChip icon={<PageIcon tab={front} />} name="This page" detail={host(front.url, true)} title={front.url}
                      removeLabel="Remove this page" onRemove={() => setThisPage(false)} />}
                    {ticket && !omitTicket && <ContextChip icon={<JiraIcon size={14} />} name={`Jira ${ticket.key}`} detail={ticket.account}
                      title={`Read ${ticket.key}, including comments and attachments, through Jira as ${ticket.account}`}
                      removeLabel="Remove Jira context" onRemove={() => setOmitTicket(true)} />}
                    {ticket && omitTicket && <button type="button" className="ask-link" onClick={() => setOmitTicket(false)}>Add Jira {ticket.key}</button>}
                    {added.map(each => <ContextChip key={each.id} icon={<PageIcon tab={each} />} name={pageName(each)} title={each.url} removeLabel={`Remove ${pageName(each)}`}
                      onRemove={() => setExtras(current => current.filter(id => id !== each.id))} />)}
                  </div>}
                  {note !== null && <div className="ask-note" role="note">{thisPage ? <Lock size={14} aria-hidden="true" /> : <Globe size={14} aria-hidden="true" />}
                    <span className="ask-grow">{note}</span>
                    {!thisPage && <button type="button" className="ask-link" onClick={() => setThisPage(true)}>Add page text</button>}</div>}
                </>}
                end={<RoleModel type="BROWSER" />}>
                {draft.trim() !== '' && <button type="button" className="agt-compose__chip" title="Starts a task on your words instead of asking" onClick={() => {
                  onStartTask([draft.trim(), front !== null && thisPage ? `Page: ${front.url}` : null].filter(Boolean).join('\n\n'));
                  unsent = null;
                }}><Play size={16} aria-hidden="true" />Start a task</button>}
              </Composer>
            </div>
          </>}
    </aside>
  );
}

function PageIcon({ tab }: { tab: Pick<InAppBrowserTab, 'favicon' | 'url'> }) {
  const [broken, setBroken] = useState(false);
  if (tab.favicon && !broken) return <img className="ask-favicon" src={tab.favicon} alt="" onError={() => setBroken(true)} />;
  return /\.pdf(?:[?#]|$)/i.test(tab.url) ? <FileText size={14} aria-hidden="true" /> : <Globe size={14} aria-hidden="true" />;
}

function Intro({ onDone }: { onDone: () => void }) {
  return <section className="ask-intro" aria-label="What Ask sends">
    <h2>What Ask sends</h2>
    <div className="ask-intro__row"><FileText size={16} aria-hidden="true" /><span>Each question goes to your AI provider with this page’s address, title and text.</span></div>
    <div className="ask-intro__row"><X size={16} aria-hidden="true" /><span>To leave the text out, remove the This page chip. Only the address goes then.</span></div>
    <div className="ask-intro__row"><Lock size={16} aria-hidden="true" /><span>Sign-in pages are never read.</span></div>
    <div className="ask-intro__row"><History size={16} aria-hidden="true" /><span>Questions and answers are kept in the Assistant’s history.</span></div>
    <div><button type="button" className="sh-button sh-button--primary" onClick={onDone}>Got it</button></div>
  </section>;
}

function Starters({ page, quote, onAsk }: { page: boolean; quote: string | null; onAsk: (text: string) => void }) {
  return <>
    <div className="ask-hello"><h2>What do you want to know?</h2>
      <p className="ask-muted">{page ? 'Ask about this page, or type @ to add other open pages.' : 'Type @ to add open pages to your question.'}</p></div>
    <div className="ask-starters" role="group" aria-label="Starter questions">
      <button type="button" className="ask-starter" disabled={!page} onClick={() => onAsk('Summarize this page')}><FileText size={16} aria-hidden="true" />
        <span className="ask-two"><span>Summarize this page</span>{!page && <span className="ask-sub">Open a web page first</span>}</span></button>
      <button type="button" className="ask-starter" disabled={quote === null} onClick={() => onAsk('Explain the selected text')}>
        <Quote size={16} aria-hidden="true" /><span className="ask-two"><span>Explain the selected text</span>
          {quote === null && <span className="ask-sub">Select text on the page first</span>}</span></button>
      <button type="button" className="ask-starter" onClick={() => onAsk('What should I do next?')}><ListChecks size={16} aria-hidden="true" />What should I do next?</button>
    </div>
  </>;
}

function Blocked({ kind, onSettings }: { kind: 'off' | 'provider'; onSettings: () => void }) {
  return <div className="ask-blank">
    <span className="ask-blank__tile">{kind === 'off' ? <Power size={20} aria-hidden="true" /> : <Plug size={20} aria-hidden="true" />}</span>
    <h2>{kind === 'off' ? 'The Assistant is off' : 'No AI provider set up'}</h2>
    <p className="ask-muted">{kind === 'off' ? 'Ask answers with the Assistant. Turn it on in Settings → Features.'
      : 'Ask needs a model that is signed in. Choose one in Settings → Models → Browser.'}</p>
    <button type="button" className="sh-button" onClick={onSettings}><Settings size={14} aria-hidden="true" />Open Settings</button>
  </div>;
}

/** The questions and answers, then what the reply being written has read so far. */
function Talk({ items, running, waiting, steps, log, conversation, tabs, onLeave, onStartTask, onRetry, onSettings }: {
  items: AssistantItemDto[];
  running: boolean;
  /** The questions still in line behind the one being answered. */
  waiting: string[];
  steps: string[];
  log: AssistantLogLineDto[];
  conversation: string;
  tabs: InAppBrowserTab[];
  onLeave: (go: () => void) => void;
  onStartTask: (draft: string) => void;
  onRetry: () => void;
  onSettings: () => void;
}) {
  const [copied, setCopied] = useState<string | null>(null);
  const targets: Record<string, AgendaTargetDto> = {};
  for (const item of items) Object.assign(targets, item.targets);
  // Reply links carry refs, so they open where the item's work lives.
  const openLink = (event: ReactMouseEvent) => {
    const anchor = event.target instanceof Element ? event.target.closest('a') : null;
    const ref = anchor === null ? null : refFromHref(anchor.getAttribute('href') ?? '');
    if (ref === null) return;
    event.preventDefault();
    if (ref in targets) onLeave(() => openTarget(targets[ref]));
  };
  const last = items.at(-1)?.id;
  const nodes: ReactNode[] = items.map((item, index) => {
    if (item.kind === 'USER') return <Question key={item.id} item={item} tabs={tabs} />;
    if (item.kind === 'REPLY') {
      const original = item.questionId ? items.find(each => each.kind === 'USER' && each.id === item.questionId) : undefined;
      const ticket = original?.ask?.jira;
      const issueId = ticket?.issueId;
      const question = original ?? items.slice(0, index).findLast(each => each.kind === 'USER');
      const pull = Object.values(item.targets).find(target => target.kind === 'PULL' && target.repo !== null && target.number !== null);
      const page = question?.ask?.pages[0]?.url;
      const draft = [question?.text, item.text, page === undefined ? null : `Page: ${page}`].filter(Boolean).join('\n\n');
      return <div key={item.id} className="ask-answer">
        <div className="ask-who"><Sparkle size={14} aria-hidden="true" />Assistant</div>
        {item.read && <span className="ask-read"><Check size={12} aria-hidden="true" />{item.read}</span>}
        <div className="ask-text">{renderMarkdown(linkRefs(item.text, item.targets))}</div>
        <div className="ask-acts">
          {pull !== undefined && <button type="button" className="sh-button" onClick={() => onLeave(() => openTarget(pull))}>
            <GitPullRequest size={14} aria-hidden="true" />Open {pull.repo}#{pull.number}</button>}
          {original && issueId && ticket?.key
            ? <button type="button" className="sh-button" onClick={() => onLeave(() => zoomReference({
              kind: 'jira', connectionId: ticket.connectionId, cloudId: ticket.cloudId, issueId, start: true,
              browserNotes: { conversationId: conversation, questionId: original.id, replyId: item.id },
            }))}><Bot size={14} aria-hidden="true" />Start task for {ticket.key}</button>
            : <button type="button" className="sh-button" onClick={() => onStartTask(draft)}><Bot size={14} aria-hidden="true" />Start a task with this</button>}
          <button type="button" className="sh-button sh-button--ghost" onClick={() => void navigator.clipboard.writeText(item.text).then(() => setCopied(item.id), () => {})}>
            {copied === item.id ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}{copied === item.id ? 'Copied' : 'Copy'}</button>
        </div>
      </div>;
    }
    if (item.kind === 'FAILURE') return <div key={item.id} className="ask-failure" role="status"><TriangleAlert size={14} aria-hidden="true" /><span className="ask-grow">{item.text}</span>
      {item.notReady && <button type="button" className="sh-button" onClick={onSettings}>Open Settings</button>}
      {!running && item.id === last && <button type="button" className="sh-button" onClick={onRetry}>Retry</button>}</div>;
    // Lists, drafts, offers, receipts and task reports have their buttons in the Assistant itself.
    return <div key={item.id} className="ask-elsewhere"><MessageSquare size={14} aria-hidden="true" /><span className="ask-grow ask-cut">{item.text}</span>
      <button type="button" className="ask-link" onClick={() => onLeave(() => openAssistant({ conversation }))}>Open in the Assistant</button></div>;
  });
  const asked = items.findLast(item => item.kind === 'USER' && !waiting.includes(item.id));
  return <div className="ask-talk" onClickCapture={openLink}>
    {nodes}
    {running && <div className="ask-answer"><div className="ask-who"><Sparkle size={14} aria-hidden="true" />Assistant</div>
      <div className="ask-steps" role="status">
        {steps.map(step => <span key={step} className="ask-step"><Check size={14} className="ask-ok" aria-hidden="true" />{step}</span>)}
        <span className="ask-step"><Loader size={14} className="ask-spin" aria-hidden="true" />{log.at(-1)?.kind === 'WRITING' ? 'Writing the answer' : 'Thinking'}
          {/* The conversation is read every second while a reply runs, which redraws this too. */}
          {asked !== undefined && <span className="ask-time" aria-hidden="true">{stopwatch(Math.max(0, Math.floor((Date.now() - Date.parse(asked.at)) / 1000)))}</span>}</span>
      </div>
      {log.length > 0 && <Log lines={log} />}</div>}
  </div>;
}

const LOG_ICONS: Partial<Record<AssistantLogLineDto['kind'], ReactNode>> = {
  CALLING: <Loader size={12} className="ask-spin" aria-label="Running" />, CALLED: <Check size={12} className="ask-ok" aria-label="Done" />,
  FAILED: <X size={12} className="ask-bad" aria-label="Failed" />,
};

/** What the reply does as it happens, in a small window that stays on its newest line unless scrolled up. */
function Log({ lines }: { lines: AssistantLogLineDto[] }) {
  return <div className="ask-log" role="log" aria-live="off" aria-label="Live log" tabIndex={0}><div>
    {lines.map((line, index) => <div key={index} className={`ask-log__line is-${line.kind.toLowerCase()}`}>{LOG_ICONS[line.kind]}<span>{line.text}</span></div>)}
  </div></div>;
}

function Question({ item, tabs }: { item: AssistantItemDto; tabs: InAppBrowserTab[] }) {
  const pages = item.ask?.pages ?? [];
  const key = item.ask?.jira?.key;
  return <div className="ask-question">
    {pages.length > 0 && <div className="ask-qchips">
      {pages.map(page => <SentPage key={page.url} page={page} tabs={tabs} />)}
      {key && <span className="ask-mini" title="The connected Jira ticket was available to Ask"><JiraIcon size={12} />{key}</span>}
    </div>}
    <div className="ask-bubble">
      {item.ask?.quote && <span className="ask-bq"><Quote size={14} aria-hidden="true" /><span className="ask-clamp">{item.ask.quote}</span></span>}
      <span>{item.text}</span>
    </div>
  </div>;
}

const SENT: Record<AssistantPageDto['read'], string> = {
  WHOLE: 'Its text went with the question.', PART: 'The first part of its text went with the question.', LEFT_OUT: 'Only its address went.',
  SIGN_IN: 'A sign-in page: only its address went.', PDF: 'A PDF: only its address went.', NOT_LOADED: 'It didn’t load: only its address went.',
};

function SentPage({ page, tabs }: { page: AssistantPageDto; tabs: InAppBrowserTab[] }) {
  const open = tabs.find(each => each.url === page.url);
  const stops = page.read === 'PART' && page.stopsAt ? ` It stops at “${page.stopsAt}”.` : '';
  return <span className="ask-mini" title={`${page.url}\n${SENT[page.read]}${stops}`}>
    <PageIcon tab={{ favicon: open?.favicon ?? null, url: page.url }} /><span className="ask-cut">{page.title || host(page.url, true)}</span>
  </span>;
}

function dayOf(iso: string): string {
  const day = new Date(iso);
  const today = new Date();
  const yesterday = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 1);
  if (day.toDateString() === today.toDateString()) return 'Today';
  if (day.toDateString() === yesterday.toDateString()) return 'Yesterday';
  return day.toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric' });
}

/** Earlier conversations, the ones about pages first to hand; the Assistant keeps the same ones. */
function Earlier({ conversations, current, onChoose }: { conversations: AssistantSummaryDto[]; current: string; onChoose: (id: string) => void }) {
  const [all, setAll] = useState(false);
  const [search, setSearch] = useState('');
  const shown = conversations.filter(each => (all || each.page) && `${each.title} ${each.page?.url ?? ''}`.toLowerCase().includes(search.trim().toLowerCase()));
  const days: { day: string; rows: AssistantSummaryDto[] }[] = [];
  for (const each of shown) {
    const day = dayOf(each.updatedAt);
    if (days.at(-1)?.day === day) days.at(-1)?.rows.push(each);
    else days.push({ day, rows: [each] });
  }
  return <div className="ask-body"><div className="ask-in ask-history">
    <label className="ask-search"><Search size={16} aria-hidden="true" />
      <input type="search" placeholder="Search conversations" aria-label="Search conversations" value={search} onChange={event => setSearch(event.target.value)} /></label>
    <div className="web-choices" role="group" aria-label="Show">
      <button type="button" className="web-choices__option" aria-pressed={!all} onClick={() => setAll(false)}>About pages</button>
      <button type="button" className="web-choices__option" aria-pressed={all} onClick={() => setAll(true)}>All</button>
    </div>
    <div>
      {days.map(group => <div key={group.day}>
        <div className="ask-day">{group.day}</div>
        {group.rows.map(each => <button key={each.id} type="button" className={`ask-hrow${each.id === current ? ' is-current' : ''}`} aria-current={each.id === current}
          onClick={() => onChoose(each.id)}>
          {each.page ? <Globe size={16} aria-hidden="true" /> : <MessageSquare size={16} aria-hidden="true" />}
          <span className="ask-two"><span className="ask-cut">{each.title}</span>{each.page && <span className="ask-sub ask-cut">{host(each.page.url, true)}</span>}</span>
          <span className="ask-time">{new Date(each.updatedAt).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' })}</span>
        </button>)}
      </div>)}
      {shown.length === 0 && <p className="ask-sub ask-none">{all ? 'No conversations yet.' : 'No conversations about pages yet.'}</p>}
    </div>
    <p className="ask-sub ask-none">The same conversations are in the Assistant (⌘J).</p>
  </div></div>;
}
