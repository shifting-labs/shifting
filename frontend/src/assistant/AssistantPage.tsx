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
import { useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type ReactNode } from 'react';
import { CircleCheck, Globe, History, LoaderCircle, MessageCircleQuestion, Search, Sparkle, SquarePen, TriangleAlert } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { AttachButton } from '../agents/AddWork';
import RoleModel from '../agents/RoleModel';
import Composer, { StopButton } from '../Composer';
import { useRunningTasks } from '../agents/RunningTasks';
import type { RunningTask } from '../agents/runningTaskModel';
import { IconButton } from '../cards/Card';
import { openTarget } from '../home/TodayList';
import type { AppNotice } from '../notices/contracts';
import { settingsRoute } from '../settings/routes';
import { useHash } from '../useHash';
import type { AgendaTargetDto, AssistantItemDto, AssistantSummaryDto } from '../types';
import { CONVERSATIONS_ROUTE, conversationFromRoute, conversationRoute, localDay, newShortcut } from './model';
import { dropFiles, useMessageFiles, type MessageFile } from './MessageFiles';
import { openReceipt } from './openReceipt';
import Transcript from './Transcript';
import { useAssistant } from './useAssistant';
import '../css/assistant.css';

const startNew = () => { window.location.hash = conversationRoute(crypto.randomUUID()); };

/** ⌘N starts a new conversation from anywhere on the page. */
const newOnShortcut = (event: ReactKeyboardEvent) => {
  if (event.defaultPrevented || !newShortcut(event)) return;
  event.preventDefault();
  startNew();
};

/** The Assistant's own page: one conversation, read whole, at `#/assistant/<id>`, and every conversation at `#/assistant`. */
export default function AssistantPage({ notices, chatEnabled }: { notices: AppNotice[]; chatEnabled: boolean }) {
  const hash = useHash();
  const id = conversationFromRoute(hash);
  return id == null ? <ConversationList /> : <ConversationPage key={id} id={id} notices={notices} chatEnabled={chatEnabled} />;
}

/**
 * One conversation as a page: its words and answers down the middle with the reply box under them, and the tasks it started beside
 * them with where each stands now.
 */
function ConversationPage({ id, notices, chatEnabled }: { id: string; notices: AppNotice[]; chatEnabled: boolean }) {
  const { view: chat, conversations, error, sending, busy, send, stop, retry, refresh } = useAssistant(true, id);
  const [draft, setDraft] = useState('');
  const [failure, setFailure] = useState<string | null>(null);
  const [answered, setAnswered] = useState<ReadonlySet<string>>(() => new Set());
  const scroller = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const [files, setFiles] = useState<readonly MessageFile[]>([]);
  const added = useMessageFiles({ files, change: setFiles, inputRef: input });
  // Words not sent are gone once the page is left, and so are their files.
  const unsent = useRef(files);
  useEffect(() => { unsent.current = files; });
  useEffect(() => () => dropFiles(unsent.current), []);
  const tasks = useRunningTasks();
  const items = chat?.items ?? [];
  const running = chat?.running ?? false;
  // A card answered here leaves at once; the notice itself goes on the next read.
  const waiting = notices.filter(notice => !answered.has(notice.id));
  const title = conversations.find(each => each.id === id)?.title ?? items.find(item => item.kind === 'USER')?.text ?? 'New conversation';
  const started = startedTasks(items);
  // The first words start the conversation; the rest answer it.
  const shape = items.length === 0 ? 'fat' : 'thin';

  useEffect(() => input.current?.focus(), []);
  useEffect(() => setAnswered(current => {
    const live = new Set([...current].filter(each => notices.some(notice => notice.id === each)));
    return live.size === current.size ? current : live;
  }), [notices]);
  // The page reads from the end, where the newest words are.
  useLayoutEffect(() => {
    const node = scroller.current;
    if (node !== null) node.scrollTop = node.scrollHeight;
  }, [items.length, running]);

  const act = (action: Promise<void>, message: string) => {
    setFailure(null);
    void action.catch(() => setFailure(message));
  };
  const attach = <AttachButton title="Add files or photos (⌘U)" enabled={!sending} onAttach={added.attach} />;
  const submit = () => {
    const text = draft.trim();
    if (!chatEnabled || text === '' || sending) return;
    void send(text, [], null, undefined, undefined, undefined, files).then(sent => {
      if (!sent) return;
      setDraft(current => current.trim() === text ? '' : current);
      dropFiles(files);
      setFiles(now => now.filter(file => !files.includes(file)));
    });
  };

  return (
    <div className="assistant-page" onKeyDown={newOnShortcut}>
      <header className="assistant-page__head">
        <span className="assistant-zoom__mark" aria-hidden="true"><Sparkle size={14} /></span>
        <h1 className="assistant-page__title" title={title}>{title}</h1>
        {busy && <span className="assistant-zoom__status"><LoaderCircle size={12} aria-hidden="true" />Running</span>}
        <span className="assistant-spacer" />
        <a className="assistant-page__link" href={CONVERSATIONS_ROUTE}><History size={14} aria-hidden="true" />All conversations</a>
        <IconButton label="New conversation" title="New conversation (⌘N)" onClick={startNew}><SquarePen size={16} aria-hidden="true" /></IconButton>
      </header>
      <div className="assistant-page__body">
        <section className="assistant-page__main" aria-label="Conversation">
          <div ref={scroller} className="assistant-page__scroll">
            <div className="assistant-page__log" role="log" aria-label="Conversation">
              {items.length === 0
                ? <p className="assistant-page__empty">Ask a question or describe a task.</p>
                : <Transcript conversation={id} chat={chat} notices={waiting} chatEnabled={chatEnabled} turns typing onShow={openTarget} onOpenReceipt={openReceipt}
                  onSettings={section => { window.location.hash = settingsRoute(section); }} onRetry={retry} onRefresh={refresh}
                  onAnswered={noticeId => { setAnswered(current => new Set(current).add(noticeId)); refresh(); }}
                  onOpenNotice={noticeId => act(window.bridge.openAppNotice(noticeId), 'Unable to open this task.')}
                  onClearNotice={noticeId => act(window.bridge.removeAppNotice(noticeId), 'Unable to clear this notice.')}
                  onFailure={setFailure} />}
            </div>
          </div>
          <div className="assistant-page__foot">
            {chatEnabled ? (
              <Composer variant={shape} inputRef={input} aria-label="Reply to the Assistant" placeholder={items.length === 0 ? 'Ask a question, or say what needs doing' : 'Reply or ask a follow-up'}
                value={draft} maxLength={16 * 1024} busy={sending}
                onChange={event => setDraft(event.target.value)} onSubmit={submit} submitEnabled={draft.trim() !== '' && !sending} showSubmit={!running || draft.trim() !== ''}
                submitLabel={busy ? 'Send after the current reply' : 'Send to the Assistant'} submitTitle={busy ? 'Answers after the current reply (Enter)' : 'Send (Enter)'}
                header={added.chips} onPaste={added.paste} add={shape === 'thin' && attach}
                notice={(added.error ?? error ?? failure) !== null && <p className="assistant-error" role="alert">{added.error ?? error ?? failure}</p>}
                trailingActions={running && draft.trim() === '' && <StopButton variant={shape} label="Stop this reply" onStop={stop} />}
                end={<RoleModel type="DEVELOPMENT" />}>{shape === 'fat' && attach}</Composer>
            ) : <p className="assistant-page__off">Turn on the Assistant in <a href={settingsRoute('features')}>Settings</a> to reply here.</p>}
          </div>
        </section>
        <aside className="assistant-page__side" aria-label="Started here">
          <h2 className="assistant-page__side-title">Started here</h2>
          {started.length === 0
            ? <p className="assistant-page__side-empty">No tasks started in this conversation.</p>
            : started.map(({ item, target }) => {
              const task = tasks.find(each => each.targetId === target.id);
              const state = taskState(task);
              return (
                <button key={item.id} type="button" className="assistant-page__task" title={state.label} onClick={() => openTarget(target)}>
                  <span className={`assistant-page__task-icon is-${state.kind}`} aria-hidden="true">{state.icon}</span>
                  <span className="assistant-page__task-text">
                    <span className="assistant-page__task-title">{task?.title ?? quotedTitle(item.text)}</span>
                    <span className="assistant-page__task-meta">{task === undefined ? state.label : `${state.label} · ${task.repository}`}</span>
                  </span>
                </button>
              );
            })}
        </aside>
      </div>
    </div>
  );
}

/** The tasks a conversation started, once each, in the order it started them. */
function startedTasks(items: AssistantItemDto[]): { item: AssistantItemDto; target: AgendaTargetDto }[] {
  const seen = new Set<string>();
  return items.flatMap(item => {
    const receipt = item.receipt;
    const target = receipt?.target ?? null;
    if (receipt?.operation !== 'START_TASK' || receipt.outcome !== 'DONE' || target === null || target.id === null || seen.has(target.id)) return [];
    seen.add(target.id);
    return [{ item, target }];
  });
}

/** A started task's title, as its receipt quotes it, such as Started “Speed up the Home page cards”; the whole line when it quotes none. */
const quotedTitle = (line: string): string => /“(.+)”/.exec(line)?.[1] ?? line;

/** Where a started task stands: still listed as running or waiting, or done once it has left that list. */
function taskState(task: RunningTask | undefined): { kind: 'working' | 'waiting' | 'failed' | 'done'; label: string; icon: ReactNode } {
  if (task?.status === 'RUNNING') return { kind: 'working', label: 'Working', icon: <LoaderCircle size={14} /> };
  if (task?.status === 'WAITING' || task?.status === 'BLOCKED') return { kind: 'waiting', label: 'Waiting on you', icon: <MessageCircleQuestion size={14} /> };
  if (task?.status === 'FAILED') return { kind: 'failed', label: 'Failed', icon: <TriangleAlert size={14} /> };
  return { kind: 'done', label: 'Done', icon: <CircleCheck size={14} /> };
}

/** Today's conversations, then yesterday's, then the earlier ones, each newest first as the list comes. */
function byDay(conversations: AssistantSummaryDto[]): { label: string; rows: AssistantSummaryDto[] }[] {
  const today = localDay(Date.now());
  const yesterday = localDay(Date.now() - 24 * 60 * 60_000);
  const groups = [{ label: 'Today', rows: [] as AssistantSummaryDto[] }, { label: 'Yesterday', rows: [] as AssistantSummaryDto[] }, { label: 'Earlier', rows: [] as AssistantSummaryDto[] }];
  for (const each of conversations) {
    const day = localDay(each.updatedAt);
    groups[day === today ? 0 : day === yesterday ? 1 : 2].rows.push(each);
  }
  return groups.filter(group => group.rows.length > 0);
}

/** Every conversation the Assistant keeps, by day, with a search over their titles; one opens as its page. */
function ConversationList() {
  // A conversation nobody wrote in yet reads as empty, so the list comes with the hook's own read of one, which New then opens.
  const [fresh] = useState(() => crypto.randomUUID());
  const { conversations } = useAssistant(true, fresh);
  const [query, setQuery] = useState('');
  const words = query.trim().toLowerCase();
  const groups = byDay(conversations.filter(each => words === '' || each.title.toLowerCase().includes(words)));
  return (
    <div className="assistant-page" onKeyDown={newOnShortcut}>
      <header className="assistant-page__head">
        <span className="assistant-zoom__mark" aria-hidden="true"><Sparkle size={14} /></span>
        <h1 className="assistant-page__title">Conversations</h1>
        <span className="assistant-spacer" />
        <label className="assistant-page__search">
          <Search size={14} aria-hidden="true" />
          <input type="search" aria-label="Search conversations" placeholder="Search conversations" value={query} onChange={event => setQuery(event.target.value)} />
        </label>
        <IconButton label="New conversation" title="New conversation (⌘N)" onClick={() => { window.location.hash = conversationRoute(fresh); }}>
          <SquarePen size={16} aria-hidden="true" />
        </IconButton>
      </header>
      <div className="assistant-page__scroll">
        <div className="assistant-page__list">
          {groups.length === 0 && <div className="assistant-page__first">
            <p className="assistant-page__empty" role="status">{words === '' ? 'No conversations yet.' : 'No matching conversations.'}</p>
            {words === ''
              ? <a className="sh-button" href={conversationRoute(fresh)}>Start a conversation <kbd>⌘N</kbd></a>
              : <button type="button" className="sh-button" onClick={() => setQuery('')}>Clear search</button>}
          </div>}
          {groups.map(group => (
            <section key={group.label} aria-label={group.label}>
              <h2 className="assistant-page__day">{group.label}</h2>
              {group.rows.map(each => (
                <a key={each.id} className="assistant-page__row" href={conversationRoute(each.id)} title={each.title}>
                  <span className="assistant-page__row-icon" aria-hidden="true">
                    {each.running ? <LoaderCircle size={14} className="is-spinning" /> : each.page != null ? <Globe size={14} /> : <History size={14} />}
                  </span>
                  <span className="assistant-page__row-title">{each.title}</span>
                  <span className="assistant-page__row-time">{each.running ? 'Running' : relativeTime(each.updatedAt, { suffix: false })}</span>
                </a>
              ))}
            </section>
          ))}
        </div>
      </div>
    </div>
  );
}
