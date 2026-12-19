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
import { useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode, type RefObject, type TextareaHTMLAttributes } from 'react';
import { BookMarked, BookOpen, Bug, CircleDot, Eraser, FileText, FlaskConical, Gauge, GitBranch, GitPullRequest, MessageSquare, NotebookPen, Plug, type LucideIcon } from 'lucide-react';
import { SourceIcon } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import type { ComposerItemDto, ComposerItemKind, ComposerSuggestionDto } from '../types';
import { referenceLabel } from './composerReference';
import { useSlackView } from '../slack/slackWorkspaces';

const COMMANDS = [
  { name: 'backport', detail: 'Backport a PR through related workspaces', icon: GitBranch },
  { name: 'artifacts', detail: 'Ask about this repository in Artifacts', icon: FileText },
];
/** For a composer in no repository: what follows goes to the chosen repository, as its own composer would send it. */
const REPOSITORY = { name: 'repo-', detail: 'Send this message to a watched repository', icon: BookMarked };
const SLACK = { name: 'slack', detail: 'Ask about Slack; messages to send come back for your Send', icon: MessageSquare };
const CONTRIBUTE = { name: 'contribute', detail: 'Find one small, worthwhile improvement', icon: GitPullRequest };
/** Completed after / where the draft begins; it opens a control instead of becoming part of the message. */
const MCP_COMMAND = { name: 'mcp', detail: 'Choose MCP servers for this conversation', icon: Plug };
/** The backend's TaskCommand.FOCUSES: the word after /contribute that narrows it to one kind of change. */
const FOCUSES = [
  { name: 'bug', detail: 'A problem users hit, with a regression test', icon: Bug },
  { name: 'performance', detail: 'Faster or leaner, with before and after numbers', icon: Gauge },
  { name: 'cleanup', detail: 'Simpler code, same behavior', icon: Eraser },
  { name: 'tests', detail: 'A missing test or a flaky one', icon: FlaskConical },
  { name: 'docs', detail: 'Docs or messages that disagree with the code', icon: BookOpen },
];
const BACKPORTS = 'Merged pull requests';
/** The words that open a list of stored items to pick from, anywhere in the draft. */
export const PICKS: Record<string, { kind: ComposerItemKind; label: string; icon: ReactNode }> = {
  pr: { kind: 'PR', label: 'Pull requests', icon: <GitPullRequest size={16} aria-hidden="true" /> },
  issue: { kind: 'ISSUE', label: 'Issues', icon: <CircleDot size={16} aria-hidden="true" /> },
  jira: { kind: 'JIRA', label: 'Jira tickets', icon: <SourceIcon source="jira" size={16} /> },
  work: { kind: 'WORK', label: 'Work items', icon: <NotebookPen size={16} aria-hidden="true" /> },
};
/** The backend's page size: a full page means there may be more. */
const PAGE_SIZE = 20;
type Cursor = { value: string; caret: number; end: number };
type Search = { query: string; start: number; end: number };
type PickSearch = Search & { kind: string };
/** `tag` is what follows @repo-: the name alone, or owner/name for a name two watched repositories share. */
type Repository = { id: string; name: string; tag: string };

/** The word being typed at the caret, as the slice of the draft it replaces when chosen. */
function word(cursor: Cursor, typed: string): Search {
  const suffix = /\S$/.test(typed) ? cursor.value.slice(cursor.caret).match(/^\S*/)?.[0] ?? '' : '';
  return { query: (typed + suffix).trim(), start: cursor.caret - typed.length, end: cursor.caret + suffix.length };
}

function itemSearch(cursor: Cursor): Search | null {
  const match = /^\s*@backport[ \t]+(\S*)$/i.exec(cursor.value.slice(0, cursor.caret));
  if (match === null) return null;
  const found = word(cursor, match[1]);
  return found.query.length > 500 || /^https?:\/\//i.test(found.query) ? null : found;
}

/** The repository being named: a leading @repo-, or the word after a leading /contribute, which needs one. Choosing replaces the whole word. */
function repositorySearch(cursor: Cursor): Search | null {
  const match = /^\s*(?:\/contribute[ \t]+(\S*)|(@repo-\S*))$/i.exec(cursor.value.slice(0, cursor.caret));
  if (match === null) return null;
  const found = word(cursor, match[1] ?? match[2]);
  const typed = found.query.toLowerCase();
  return { ...found, query: typed.startsWith('@repo-') ? found.query.slice(6) : '@repo-'.startsWith(typed) ? '' : found.query };
}

/** A pr:, issue:, jira: or work: word at the caret, wherever it is, and what follows its colon. Choosing replaces the whole word. */
function pickSearch(cursor: Cursor): PickSearch | null {
  const match = /(?:^|\s)((pr|issue|jira|work):\S*)$/i.exec(cursor.value.slice(0, cursor.caret));
  if (match === null) return null;
  const found = word(cursor, match[1]);
  return { ...found, query: found.query.slice(match[2].length + 1), kind: match[2].toLowerCase() };
}

/** The word after /contribute, which in a composer in no repository comes after its @repo- on either side. */
function focusSearch(cursor: Cursor, scoped: boolean): Search | null {
  const match = (scoped ? /^\s*(?:\/contribute[ \t]+@repo-\S+|@repo-\S+[ \t]+\/contribute)[ \t]+(\S*)$/i : /^\s*\/contribute[ \t]+(\S*)$/i)
    .exec(cursor.value.slice(0, cursor.caret));
  return match === null ? null : word(cursor, match[1]);
}

/**
 * Command completion and repository suggestions share one caret and one keyboard selection. With `repository`, for a composer that
 * lives in no repository, @repo- names a watched repository that the rest of the message goes to, and `preferred` (its owner/name or
 * workspace id) leads the list.
 */
export function useTaskSuggestions({ draft, onDraftChange, workspaceId, inputRef, disabled, backport, artifacts, referenceSelected = false, onChooseReference, repository,
  onOpenMcp, onPick, agents }: {
  draft: string;
  onDraftChange: (draft: string) => void;
  workspaceId?: string;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  disabled: boolean;
  backport: boolean;
  artifacts: boolean;
  referenceSelected?: boolean;
  onChooseReference?: (item: ComposerSuggestionDto) => void;
  repository?: { preferred: string | null };
  /** Offers /mcp, which opens the MCP server picker. */
  onOpenMcp?: () => void;
  /** Offers pr:, issue:, jira: and work: lists; puts the chosen item in place of `[start, end)` and gives the caret after it. */
  onPick?: (start: number, end: number, item: ComposerItemDto) => number;
  /** A card's own agents, which @ offers in place of every command, / ones included: the words go straight to the one named first. */
  agents?: { name: string; detail: string; icon: LucideIcon }[];
}) {
  const listId = useId();
  const scoped = repository !== undefined;
  const [repositories, setRepositories] = useState<Repository[] | null>(null);
  const [repositoryVisit, setRepositoryVisit] = useState(0);
  const composing = useRef(false);
  const nextCaret = useRef<number | null>(null);
  const dismissed = useRef<Cursor | null>(null);
  const [cursor, setCursor] = useState<Cursor | null>(null);
  // -1 is the list's default: its first row, or none while an optional focus waits for a typed letter or an arrow key.
  const [chosen, setChosen] = useState(-1);
  const [loaded, setLoaded] = useState<{ key: string; items: ComposerSuggestionDto[]; error: string | null; page: number; more: boolean } | null>(null);
  const [loadingMore, setLoadingMore] = useState<string | null>(null);
  const [picked, setPicked] = useState<{ key: string; items: ComposerItemDto[]; error: string | null } | null>(null);
  // @Slack reads through the Settings → Slack sign-ins, so it is offered once there is one.
  const slack = (useSlackView()?.workspaces.length ?? 0) > 0;
  const offered = agents ?? (scoped ? (slack ? [REPOSITORY, SLACK] : [REPOSITORY]) : COMMANDS.filter(entry => entry.name === 'artifacts' ? artifacts : backport));
  const current = !disabled && cursor?.value === draft && cursor.caret === cursor.end ? cursor : null;
  const typed = current === null || referenceSelected || !backport ? null : itemSearch(current);
  const search = typed === null || !workspaceId ? null : typed;
  const query = search?.query;
  const key = query === undefined ? null : JSON.stringify([workspaceId, query]);
  const result = loaded?.key === key ? loaded : null;
  const items = result?.items ?? [];
  const more = result !== null && loadingMore === result.key;
  const pickWord = current === null || onPick === undefined || search !== null ? null : pickSearch(current);
  // A repository's composer lists only its own items; one in no repository lists everything stored.
  const pickScope = scoped ? undefined : workspaceId;
  const pickKey = pickWord === null ? null : JSON.stringify([pickWord.kind, pickWord.query, pickScope ?? null]);
  const pickResult = picked?.key === pickKey ? picked : null;
  const pickItems = pickResult?.items ?? [];
  const repositoryWord = !scoped || current === null || pickWord !== null ? null : repositorySearch(current);
  const preferred = repository?.preferred?.toLowerCase();
  const leads = (each: Repository) => each.id === repository?.preferred || each.name.toLowerCase() === preferred;
  const found = repositoryWord === null ? null : (repositories ?? [])
    .filter(each => each.name.toLowerCase().includes(repositoryWord.query.toLowerCase()))
    .sort((a, b) => Number(leads(b)) - Number(leads(a)));
  const focusWord = current === null || agents !== undefined || search !== null || found !== null || pickWord !== null ? null : focusSearch(current, scoped);
  // A word that names no focus closes the list, so Enter sends it as the user's own instructions.
  const focuses = focusWord === null ? null : FOCUSES.filter(each => each.name.startsWith(focusWord.query.toLowerCase()));
  const focusing = focuses !== null && focuses.length > 0 ? focuses : null;
  const listing = search !== null || pickWord !== null || found !== null || focusing !== null;
  const before = current === null || listing ? null : draft.slice(0, current.caret);
  const mention = before === null ? null : /^\s*@([^\s@]*)$/.exec(before);
  // A slash command leads the draft, or in a composer in no repository follows its @repo-.
  const slash = before === null || agents !== undefined ? null : (scoped ? /^(\s*(?:@repo-\S+[ \t]+)?)\/(\S*)$/ : /^(\s*)\/(\S*)$/).exec(before);
  const slashWord = slash === null || current === null ? null : word(current, '/' + slash[2]);
  const commands = slash !== null && slashWord !== null
    ? [CONTRIBUTE, ...(onOpenMcp !== undefined && slash[1].trim() === '' ? [MCP_COMMAND] : [])].filter(entry => `/${entry.name}`.startsWith(slashWord.query.toLowerCase()))
    : mention === null || current === null ? []
    : offered.filter(entry => entry.name.startsWith((mention[1] + (draft.slice(current.caret).match(/^\S*/)?.[0] ?? '')).toLowerCase()));
  const open = commands.length > 0 || listing;
  const count = search !== null ? items.length : pickWord !== null ? pickItems.length : found !== null ? found.length : focusing !== null ? focusing.length
    : commands.length;
  const active = chosen >= 0 && chosen < count ? chosen : focusing !== null && focusWord?.query === '' ? -1 : 0;
  const optionId = (index: number) => `${listId}-${search !== null ? items[index].number : pickWord !== null ? pickItems[index].ref : found !== null ? found[index].id
    : focusing !== null ? focusing[index].name : commands[index].name}`;
  const activeId = count > 0 && active >= 0 ? optionId(active) : undefined;

  useEffect(() => {
    if (!scoped) return;
    let live = true;
    // A failed read lists no repositories; @repo- typed out in full still sends.
    void window.bridge.listWorkspaces().then(
      workspaces => {
        if (!live) return;
        const shared = (repo: string) => workspaces.filter(each => each.monitoredRepo.toLowerCase() === repo.toLowerCase()).length > 1;
        setRepositories(workspaces.map(each => {
          const name = `${each.monitoredOwner}/${each.monitoredRepo}`;
          return { id: each.id, name, tag: shared(each.monitoredRepo) ? name : each.monitoredRepo };
        }));
      },
      () => { if (live) setRepositories([]); },
    );
    return () => { live = false; };
  }, [scoped, repositoryVisit]);

  useEffect(() => {
    if (key === null || query === undefined || !workspaceId) return;
    let live = true;
    const timer = window.setTimeout(() => {
      void window.bridge.getComposerSuggestions(workspaceId, query).then(
        items => { if (live) setLoaded({ key, items, error: null, page: 1, more: items.length === PAGE_SIZE }); },
        failure => { if (live) setLoaded({ key, items: [], error: errorMessage(failure), page: 1, more: false }); },
      );
    }, query === '' ? 0 : 180);
    return () => { live = false; window.clearTimeout(timer); };
  }, [key, query, workspaceId]);

  const pickKind = pickWord === null ? undefined : PICKS[pickWord.kind].kind;
  const pickQuery = pickWord?.query;
  useEffect(() => {
    if (pickKey === null || pickKind === undefined || pickQuery === undefined) return;
    let live = true;
    const timer = window.setTimeout(() => {
      void window.bridge.searchComposerItems(pickKind, pickQuery, pickScope).then(
        items => { if (live) setPicked({ key: pickKey, items, error: null }); },
        failure => { if (live) setPicked({ key: pickKey, items: [], error: errorMessage(failure) }); },
      );
    }, pickQuery === '' ? 0 : 180);
    return () => { live = false; window.clearTimeout(timer); };
  }, [pickKey, pickKind, pickQuery, pickScope]);

  const loadMore = () => {
    if (result === null || !result.more || more || query === undefined || !workspaceId) return;
    const { key: from, page } = result;
    setLoadingMore(from);
    void window.bridge.getComposerSuggestions(workspaceId, query, page + 1).then(
      next => setLoaded(current => current?.key !== from ? current : { ...current, page: page + 1, more: next.length === PAGE_SIZE,
        items: [...current.items, ...next.filter(item => !current.items.some(each => each.number === item.number))] }),
      () => setLoaded(current => current?.key !== from ? current : { ...current, more: false }),
    ).finally(() => setLoadingMore(current => current === from ? null : current));
  };

  const update = (input: HTMLTextAreaElement) => {
    const position = { value: input.value, caret: input.selectionStart, end: input.selectionEnd };
    if (composing.current || (dismissed.current?.value === position.value && dismissed.current.caret === position.caret)) return;
    dismissed.current = null;
    setCursor(position);
    if (position.value !== cursor?.value || position.caret !== cursor.caret) setChosen(-1);
  };
  useLayoutEffect(() => {
    if (nextCaret.current === null || inputRef.current === null) return;
    inputRef.current.focus();
    inputRef.current.setSelectionRange(nextCaret.current, nextCaret.current);
    nextCaret.current = null;
    update(inputRef.current);
  });
  useEffect(() => {
    if (activeId !== undefined) document.getElementById(activeId)?.scrollIntoView({ block: 'nearest' });
  }, [activeId]);
  const dismiss = () => {
    dismissed.current = cursor;
    setCursor(null);
  };
  /** Puts `text` in place of the draft's [start, end) and the caret after it. */
  const replace = (start: number, end: number, text: string) => {
    nextCaret.current = start + text.length;
    onDraftChange(draft.slice(0, start) + text + draft.slice(end).trimStart());
  };
  const choose = (index: number) => {
    if (pickWord !== null && onPick !== undefined) nextCaret.current = onPick(pickWord.start, pickWord.end, pickItems[index]);
    else if (found !== null && repositoryWord !== null) replace(repositoryWord.start, repositoryWord.end, `@repo-${found[index].tag} `);
    else if (focusing !== null && focusWord !== null) replace(focusWord.start, focusWord.end, `${focusing[index].name} `);
    else if (slashWord !== null && commands[index] === MCP_COMMAND) {
      onDraftChange(draft.replace(/^\s*\/\S*\s*/, ''));
      onOpenMcp?.();
    }
    else if (slashWord !== null) replace(slashWord.start, slashWord.end, `/${commands[index].name} `);
    else if (search === null) {
      const name = commands[index].name;
      const rest = draft.replace(/^\s*@\S*\s*/, '');
      // @repo- takes its repository right after the dash, so the list of repositories opens next.
      const head = name === REPOSITORY.name ? `@${name}` : `@${name} `;
      nextCaret.current = head.length;
      onDraftChange(name === REPOSITORY.name && rest !== '' ? `${head} ${rest}` : head + rest);
    }
    else {
      const prefix = draft.slice(0, search.start) + items[index].url + ' ';
      onChooseReference?.(items[index]);
      nextCaret.current = onChooseReference === undefined ? prefix.length : search.start + referenceLabel(items[index]).length + 1;
      onDraftChange(prefix + draft.slice(search.end).trimStart());
    }
    setCursor(null);
    setChosen(-1);
  };
  const inputProps: TextareaHTMLAttributes<HTMLTextAreaElement> = {
    'aria-autocomplete': 'list',
    'aria-expanded': open,
    'aria-controls': open ? listId : undefined,
    'aria-activedescendant': activeId,
    onChange: event => { onDraftChange(event.currentTarget.value); update(event.currentTarget); },
    onFocus: event => {
      dismissed.current = null;
      update(event.currentTarget);
      if (scoped) setRepositoryVisit(visit => visit + 1);
    },
    onSelect: event => update(event.currentTarget),
    onBlur: () => setCursor(null),
    onCompositionStart: () => { composing.current = true; setCursor(null); },
    onCompositionEnd: event => { composing.current = false; update(event.currentTarget); },
    onKeyDown: event => {
      if (!open || event.nativeEvent.isComposing || composing.current) return;
      if (event.key === 'Escape') {
        event.preventDefault();
        dismiss();
      }
      else if ((event.key === 'Enter' || event.key === 'Tab') && !event.shiftKey) {
        // An optional focus nobody picked leaves Enter to send and Tab to move on.
        if (active < 0) return;
        // While searching, Enter must never turn an unselected query into a task.
        if (event.key === 'Enter' || count > 0) event.preventDefault();
        if (count > 0) choose(active);
      }
      else if (event.key === 'ArrowDown' && search !== null && active === count - 1 && result?.more) {
        event.preventDefault();
        loadMore();
      }
      else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault();
        if (count > 0) setChosen(active < 0 ? (event.key === 'ArrowDown' ? 0 : count - 1) : (active + (event.key === 'ArrowDown' ? 1 : count - 1)) % count);
      }
    },
  };
  return {
    inputProps,
    list: open && <div className={`agt-mentions${search === null && found === null && pickWord === null ? '' : ' is-items'}`} id={listId} role="listbox"
      aria-label={search !== null ? BACKPORTS : pickWord !== null ? PICKS[pickWord.kind].label : found !== null ? 'Repositories'
        : focusing !== null ? 'Contribution focus' : 'Task suggestions'}
      aria-busy={search !== null ? result === null || more : pickWord !== null ? pickResult === null : found !== null && repositories === null}
      onScroll={event => { const list = event.currentTarget; if (search !== null && list.scrollTop + list.clientHeight >= list.scrollHeight - 48) loadMore(); }}>
      {pickWord !== null ? <>
        <div className="agt-mentions__heading">{PICKS[pickWord.kind].label}<span>Search by title or number</span></div>
        {pickItems.map((item, index) => <button key={item.ref} type="button" title={item.title} id={optionId(index)} role="option" aria-selected={index === active}
          tabIndex={-1} onMouseDown={event => event.preventDefault()} onClick={() => choose(index)}>
          {PICKS[pickWord.kind].icon}
          <span className="agt-mentions__item"><strong>{item.title}</strong><span>{[item.number, item.where].filter(Boolean).join(' · ')}</span></span>
        </button>)}
        {pickItems.length === 0 && <div className="agt-mentions__status" role="status">
          {pickResult === null ? 'Searching…' : pickResult.error !== null ? `Could not search: ${pickResult.error}` : 'No matching items'}
        </div>}
      </> : found !== null ? <>
        <div className="agt-mentions__heading">Repositories<span>Search by name</span></div>
        {found.map((each, index) => <button key={each.id} type="button" id={optionId(index)} role="option" aria-selected={index === active}
          tabIndex={-1} onMouseDown={event => event.preventDefault()} onClick={() => choose(index)}>
          <BookMarked size={16} aria-hidden="true" />{each.name}
        </button>)}
        {found.length === 0 && <div className="agt-mentions__status" role="status">{repositories === null ? 'Loading repositories…' : 'No matching repositories'}</div>}
      </> : focusing !== null ? focusing.map((entry, index) => <button key={entry.name} type="button" id={optionId(index)} role="option"
        aria-selected={index === active} tabIndex={-1} onMouseDown={event => event.preventDefault()} onClick={() => choose(index)}>
        <entry.icon size={16} aria-hidden="true" />{entry.name}<span>{entry.detail}</span>
      </button>) : search === null ? commands.map((entry, index) => <button key={entry.name} type="button" id={optionId(index)} role="option" aria-selected={index === active}
        tabIndex={-1} onMouseDown={event => event.preventDefault()} onClick={() => choose(index)}>
        <entry.icon size={16} aria-hidden="true" />{slashWord !== null ? '/' : '@'}{entry.name}<span>{entry.detail}</span>
      </button>) : <>
        <div className="agt-mentions__heading">{BACKPORTS}<span>Search by title or number</span></div>
        {items.map((item, index) => <button key={item.number} type="button" title={item.title} id={optionId(index)} role="option" aria-selected={index === active}
          tabIndex={-1} onMouseDown={event => event.preventDefault()} onClick={() => choose(index)}>
          <GitPullRequest size={16} aria-hidden="true" />
          <span className="agt-mentions__item"><strong>{item.title}</strong><span>#{item.number} · {item.author}</span></span>
        </button>)}
        {more && <div className="agt-mentions__status" role="status">Loading more…</div>}
        {items.length === 0 && <div className="agt-mentions__status" role="status">
          {result === null ? 'Loading suggestions…' : result.error !== null ? `Could not load suggestions: ${result.error}` : 'No matching results'}
        </div>}
      </>}
    </div>,
  };
}
