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
import { ago, relativeTime } from '@shifting/ui/relativeTime';
import { ArrowLeft, Check, Hash, LoaderCircle, Lock, MessageCircleQuestion, Plus, RefreshCw, Reply, Search, Send, Sparkles, Undo2 } from 'lucide-react';
import { useCallback, useEffect, useId, useMemo, useRef, useState, type ReactNode } from 'react';
import type { SlackChannelDto, SlackChannelReadDto, SlackThreadDto, SlackViewDto, SlackWorkspaceChannelsDto } from '../types';
import { errorMessage } from '../errorMessage';
import { undoSeconds, type Held, type useHolds } from '../home/hold';
import { openAssistant } from '../assistant/model';
import { SlackFace, WorkspaceFace } from './SlackFace';
import { SlackText } from './slackText';
import { useSentUsingClaude } from './slackWorkspaces';

type Holds = ReturnType<typeof useHolds>;

/** A channel the user opened, in the Slack workspace it belongs to. */
export type OpenChannel = { serverId: string; channel: SlackChannelDto };

const CHANNELS_CHANGED = 'shifting:slack-channels-changed';
const sentAt = (ts: string) => Number(ts) * 1000;

/** The channels the user added, by Slack workspace, read again whenever they change here. */
export function useAddedChannels(): SlackWorkspaceChannelsDto[] {
  const [added, setAdded] = useState<SlackWorkspaceChannelsDto[]>([]);
  useEffect(() => {
    const read = () => { void window.bridge.getSlackChannels?.().then(setAdded, () => {}); };
    read();
    window.addEventListener(CHANNELS_CHANGED, read);
    return () => window.removeEventListener(CHANNELS_CHANGED, read);
  }, []);
  return added;
}

/** The channels the user added, under each workspace's name once there are two, and Add channel above them. */
export function ChannelList({ view, added, names, open, onOpen }: {
  view: SlackViewDto;
  added: SlackWorkspaceChannelsDto[];
  names: Map<string, string>;
  open: OpenChannel | null;
  onOpen: (open: OpenChannel) => void;
}) {
  const [picking, setPicking] = useState(false);
  const signedIn = view.workspaces.filter(workspace => workspace.profile !== null);
  const total = added.reduce((count, workspace) => count + workspace.channels.length, 0);
  return (
    <>
      <div className="slk-add">
        <Button type="button" variant="outline" size="sm" className="slk-add__button" aria-haspopup="dialog" aria-expanded={picking} disabled={signedIn.length === 0}
          onClick={() => setPicking(!picking)}>
          <Plus aria-hidden="true" />Add channel
        </Button>
        {picking && <ChannelPicker view={view} added={added} names={names} onClose={() => setPicking(false)} />}
      </div>
      {total === 0 && (
        <div className="slk-center is-list">
          <span className="slk-tile is-lg"><Hash aria-hidden="true" /></span>
          <p>Add the channels you follow.</p>
          <p className="slk-cap slk-wrap">Only channels you add show here. Each is read when you open it.</p>
        </div>
      )}
      {added.filter(workspace => workspace.channels.length > 0).map(workspace => (
        <div key={workspace.serverId} role="group" aria-label={names.get(workspace.serverId) ?? 'Channels you added'}>
          <h2 className="slk-group">{names.get(workspace.serverId) ?? 'Channels you added'}</h2>
          {workspace.channels.map(channel => {
            const on = open?.serverId === workspace.serverId && open.channel.id === channel.id;
            return (
              <button key={channel.id} type="button" className={`slk-channel${on ? ' is-on' : ''}`} aria-current={on}
                onClick={() => onOpen({ serverId: workspace.serverId, channel })}>
                {channel.secret ? <Lock size={14} aria-hidden="true" /> : <Hash size={14} aria-hidden="true" />}
                <span className="slk-cut slk-channel__name">{channel.name}</span>
                <span className="slk-cut slk-cap">{channel.purpose}</span>
              </button>
            );
          })}
        </div>
      ))}
      {total > 0 && <p className="slk-cap slk-wrap slk-note">Slack doesn’t share unread counts with agents, so none show here.</p>}
    </>
  );
}

/** The user's channels in one Slack workspace, as Slack lists them; checking one adds it, unchecking takes it out. */
function ChannelPicker({ view, added, names, onClose }: {
  view: SlackViewDto; added: SlackWorkspaceChannelsDto[]; names: Map<string, string>; onClose: () => void;
}) {
  const signedIn = view.workspaces.filter(workspace => workspace.profile !== null);
  const [serverId, setServerId] = useState(signedIn[0]?.serverId ?? '');
  const [mine, setMine] = useState<SlackChannelDto[] | null>(null);
  const [filter, setFilter] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  const filterId = useId();
  const chosen = useMemo(() => added.find(workspace => workspace.serverId === serverId)?.channels ?? [], [added, serverId]);

  const load = useCallback((fresh: boolean) => {
    setMine(null);
    setError(null);
    window.bridge.getMySlackChannels(serverId, fresh).then(setMine, failure => setError(errorMessage(failure)));
  }, [serverId]);
  useEffect(() => { if (serverId !== '') load(false); }, [load, serverId]);
  useEffect(() => {
    const away = (event: MouseEvent) => { if (box.current !== null && !box.current.parentElement?.contains(event.target as Node)) onClose(); };
    const escape = (event: KeyboardEvent) => { if (event.key === 'Escape') onClose(); };
    document.addEventListener('mousedown', away);
    document.addEventListener('keydown', escape);
    return () => { document.removeEventListener('mousedown', away); document.removeEventListener('keydown', escape); };
  }, [onClose]);

  const toggle = async (channel: SlackChannelDto) => {
    setBusy(true);
    setError(null);
    try {
      const next = chosen.some(each => each.id === channel.id) ? chosen.filter(each => each.id !== channel.id) : [...chosen, channel];
      await window.bridge.saveSlackChannels(serverId, next);
      window.dispatchEvent(new Event(CHANNELS_CHANGED));
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setBusy(false);
    }
  };

  const words = filter.trim().toLowerCase();
  const shown = (mine ?? []).filter(channel => words === '' || channel.name.toLowerCase().includes(words));
  const workspaceName = names.get(serverId) ?? view.workspaces.find(workspace => workspace.serverId === serverId)?.profile?.workspace ?? 'Slack';
  return (
    <div ref={box} className="slk-picker" role="dialog" aria-label="Add channel">
      {signedIn.length > 1 && (
        <div className="slk-seg slk-picker__workspaces" role="group" aria-label="Slack workspace">
          {signedIn.map(workspace => (
            <button key={workspace.serverId} type="button" aria-pressed={workspace.serverId === serverId} onClick={() => setServerId(workspace.serverId)}>
              <WorkspaceFace name={names.get(workspace.serverId) ?? workspace.profile?.workspace ?? 'Slack'} />
              {names.get(workspace.serverId) ?? workspace.profile?.workspace ?? 'Slack'}
            </button>
          ))}
        </div>
      )}
      <label className="slk-search is-small" htmlFor={filterId}>
        <Search aria-hidden="true" />
        <span className="sr-only">Find a channel</span>
        <input id={filterId} value={filter} placeholder={`Find a channel in ${workspaceName}`} onChange={event => setFilter(event.target.value)} autoFocus />
      </label>
      {error !== null && <p className="slk-error is-inline" role="alert">{error}</p>}
      {mine === null && error === null && <p className="slk-cap slk-picker__note"><LoaderCircle size={12} className="sh-spinner is-spinning" aria-hidden="true" /> Reading your channels</p>}
      <div className="slk-picker__list" role="group" aria-label={`Your channels in ${workspaceName}`}>
        {shown.map(channel => {
          const on = chosen.some(each => each.id === channel.id);
          return (
            <button key={channel.id} type="button" role="menuitemcheckbox" aria-checked={on} className="slk-picker__item" disabled={busy} onClick={() => void toggle(channel)}>
              {channel.secret ? <Lock size={14} aria-hidden="true" /> : <Hash size={14} aria-hidden="true" />}
              <span className="slk-cut">{channel.name}</span>
              {on && <Check size={14} className="slk-picker__check" aria-hidden="true" />}
            </button>
          );
        })}
      </div>
      {mine !== null && (
        <div className="slk-picker__foot">
          <span className="slk-cap">{mine.length === 0 ? 'Slack lists no channels you’re in.' : `${mine.length} of your channels`}</span>
          <Button type="button" variant="ghost" size="sm" onClick={() => load(true)}>Read again</Button>
        </div>
      )}
    </div>
  );
}

/** One channel, read when opened and kept two minutes; a message's replies open its thread here, and the box posts to the channel or thread. */
export function ChannelReader({ open, workspace, now, holds, hold, undo }: {
  open: OpenChannel;
  /** The channel's Slack workspace, named once there are two. */
  workspace?: string;
  now: number;
  holds: Held[];
  hold: Holds['hold'];
  undo: Holds['undo'];
}) {
  const { serverId, channel } = open;
  const [read, setRead] = useState<SlackChannelReadDto | null>(null);
  const [earlier, setEarlier] = useState<SlackChannelReadDto['messages']>([]);
  const [thread, setThread] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [reading, setReading] = useState(false);

  const load = useCallback(async (fresh: boolean) => {
    setReading(true);
    setError(null);
    try {
      setRead(await window.bridge.readSlackChannel(serverId, channel.id, null, fresh));
      setEarlier([]);
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setReading(false);
    }
  }, [serverId, channel.id]);
  useEffect(() => {
    setRead(null);
    setThread(null);
    void load(false);
  }, [load]);

  const cursor = earlier.length > 0 ? null : read?.earlier ?? null;
  const more = async () => {
    if (read?.earlier == null) return;
    setReading(true);
    try {
      const page = await window.bridge.readSlackChannel(serverId, channel.id, read.earlier, false);
      setEarlier(page.messages);
      setRead({ ...read, earlier: page.earlier });
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setReading(false);
    }
  };

  const messages = [...earlier, ...(read?.messages ?? [])];
  const names = Object.fromEntries(messages.map(message => [message.authorId, message.authorName]));
  const ask = () => openAssistant({ conversation: crypto.randomUUID(), draft: 'What’s new here that I should know?',
    about: { kind: 'slack', name: `#${channel.name}`, detail: workspace ?? 'channel', words: `@slack About the Slack channel #${channel.name}: ` } });

  if (thread !== null) {
    const root = messages.find(message => message.ts === thread);
    return <ChannelThread open={open} root={root ?? null} threadTs={thread} names={names} now={now} holds={holds} hold={hold} undo={undo} onBack={() => setThread(null)} />;
  }
  return (
    <>
      <div className="slk-reader__bar">
        <span className="slk-tile">{channel.secret ? <Lock size={16} aria-hidden="true" /> : <Hash size={16} aria-hidden="true" />}</span>
        <span className="slk-channel__title">{channel.name}</span>
        {workspace !== undefined && <span className="slk-cap">{workspace}</span>}
        <span className="slk-cut slk-cap slk-grow">{channel.purpose}</span>
        <span className="slk-cap">{reading ? 'Reading' : read === null ? '' : `Read ${ago(read.readAt, now)}`}</span>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="Read again" title="Read again" disabled={reading} onClick={() => void load(true)}>
          {reading ? <LoaderCircle className="sh-spinner is-spinning" aria-hidden="true" /> : <RefreshCw aria-hidden="true" />}
        </Button>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="Ask about this channel" title="Ask about this channel" onClick={ask}>
          <MessageCircleQuestion aria-hidden="true" />
        </Button>
      </div>
      {error !== null && read === null
        ? (
          <div className="slk-center">
            <p>Couldn’t read #{channel.name}.</p>
            <p className="slk-cap slk-wrap">{error}</p>
            <Button type="button" variant="outline" size="sm" onClick={() => void load(true)}><RefreshCw aria-hidden="true" />Try again</Button>
          </div>
        )
        : (
          <div className="slk-messages">
            {cursor !== null && <Button type="button" variant="ghost" size="sm" className="slk-earlier" disabled={reading} onClick={() => void more()}>Earlier messages</Button>}
            {read === null && <p className="slk-cap slk-center"><LoaderCircle size={14} className="sh-spinner is-spinning" aria-hidden="true" /> Reading #{channel.name}</p>}
            {messages.map(message => (
              <Message key={message.ts} serverId={serverId} userId={message.authorId} name={message.authorName} text={message.text} names={names}
                time={relativeTime(sentAt(message.ts), { suffix: false, now })}>
                {message.replies > 0 && (
                  <button type="button" className="slk-replies" onClick={() => setThread(message.ts)}>
                    <Reply size={14} aria-hidden="true" />Replies {message.replies}
                  </button>
                )}
              </Message>
            ))}
            {error !== null && read !== null && <p className="slk-error is-inline" role="alert">{error}</p>}
          </div>
        )}
      {read !== null && (
        <Composer open={open} threadTs={null} conversationTs={read.messages[read.messages.length - 1]?.ts ?? null} place={`Message #${channel.name}`}
          now={now} holds={holds} hold={hold} undo={undo} onSent={() => void load(true)} />
      )}
    </>
  );
}

function ChannelThread({ open, root, threadTs, names, now, holds, hold, undo, onBack }: {
  open: OpenChannel; root: SlackChannelReadDto['messages'][number] | null; threadTs: string; names: Record<string, string>; now: number;
  holds: Held[]; hold: Holds['hold']; undo: Holds['undo']; onBack: () => void;
}) {
  const [thread, setThread] = useState<SlackThreadDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const load = useCallback(() => {
    setError(null);
    window.bridge.getSlackThread(open.channel.id, threadTs, open.serverId).then(setThread, failure => setError(errorMessage(failure)));
  }, [open.channel.id, open.serverId, threadTs]);
  useEffect(load, [load]);
  const posts = thread?.posts ?? (root === null ? [] : [root]);
  const people = { ...names, ...Object.fromEntries(posts.map(post => [post.authorId, post.authorName])) };
  return (
    <>
      <div className="slk-reader__bar">
        <Button type="button" variant="ghost" size="sm" onClick={onBack}><ArrowLeft aria-hidden="true" />{open.channel.name}</Button>
        <span className="slk-cap slk-grow">Thread</span>
      </div>
      <div className="slk-messages">
        {posts.map((post, index) => (
          <Message key={post.ts} serverId={open.serverId} userId={post.authorId} name={post.authorName} text={post.text} names={people}
            time={relativeTime(sentAt(post.ts), { suffix: false, now })}>
            {index === 0 && posts.length > 1 && <span className="slk-day">{posts.length - 1} {posts.length === 2 ? 'reply' : 'replies'}</span>}
          </Message>
        ))}
        {thread === null && error === null && <p className="slk-cap"><LoaderCircle size={14} className="sh-spinner is-spinning" aria-hidden="true" /> Reading the thread</p>}
        {error !== null && <p className="slk-error is-inline" role="alert">{error} <button type="button" className="slk-link" onClick={load}>Try again</button></p>}
      </div>
      <Composer open={open} threadTs={threadTs} conversationTs={threadTs} place="Reply in thread" now={now} holds={holds} hold={hold} undo={undo} onSent={load} />
    </>
  );
}

function Message({ serverId, userId, name, text, names, time, children }: {
  serverId: string; userId: string; name: string; text: string; names: Record<string, string>; time: string; children?: ReactNode;
}) {
  return (
    <div className="slk-message">
      <SlackFace serverId={serverId} userId={userId} name={name} className="slk-avatar" />
      <div className="slk-message__body">
        <div className="slk-line"><span>{name}</span><span className="slk-cap">{time}</span></div>
        <div className="slk-message__text"><SlackText text={text} names={names} /></div>
        {children}
      </div>
    </div>
  );
}

/**
 * The box under a channel or one of its threads: Send posts the words as the user after five seconds with Undo, and Polish suggests better
 * words from the conversation, which the user uses or drops.
 */
function Composer({ open, threadTs, conversationTs, place, now, holds, hold, undo, onSent }: {
  open: OpenChannel; threadTs: string | null; conversationTs: string | null; place: string; now: number;
  holds: Held[]; hold: Holds['hold']; undo: Holds['undo']; onSent: () => void;
}) {
  const key = `slack-channel:${open.serverId}:${open.channel.id}:${threadTs ?? ''}`;
  const [text, setText] = useState('');
  const [polished, setPolished] = useState<string | null>(null);
  const [polishing, setPolishing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const held = holds.find(each => each.key === key && (each.phase === 'held' || each.phase === 'running'));
  const failed = holds.find(each => each.key === key && each.phase === 'failed');
  const boxId = useId();
  const sentUsingClaude = useSentUsingClaude(open.serverId);
  const reply = (words: string) => ({ serverId: open.serverId, channelId: open.channel.id, threadTs, conversationTs: conversationTs ?? threadTs ?? '', text: words });

  const send = () => {
    const words = text.trim();
    if (words === '') return;
    setError(null);
    hold(key, { pending: 'Sending', done: 'Sent', icon: Send, tone: 'link' }, { verdict: words.slice(0, 120), itemKey: `#${open.channel.name}`, by: 'Slack' }, async () => {
      await window.bridge.sendSlackReply(reply(words));
      setText('');
      setPolished(null);
      onSent();
    });
  };
  const polish = async () => {
    if (text.trim() === '' || conversationTs === null) return;
    setPolishing(true);
    setError(null);
    try {
      setPolished(await window.bridge.polishSlackReply(reply(text.trim())));
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setPolishing(false);
    }
  };

  if (held !== undefined) {
    return (
      <div className="slk-held" role="status">
        {held.phase === 'running' ? <LoaderCircle size={14} className="sh-spinner is-spinning" aria-hidden="true" /> : <Send size={14} aria-hidden="true" />}
        <span>{held.pending}</span>
        <span className="slk-cut slk-muted">{held.verdict}</span>
        <span className="slk-grow" />
        {held.phase === 'held' && <Button type="button" variant="outline" size="sm" onClick={() => undo(key)}><Undo2 aria-hidden="true" />Undo {undoSeconds(held, now)}</Button>}
      </div>
    );
  }
  return (
    <div className="slk-composer">
      {polished !== null && (
        <div className="slk-polished">
          <div className="slk-line"><Sparkles size={14} className="slk-ai" aria-hidden="true" /><span className="slk-ai">Polished</span><span className="slk-grow" />
            <Button type="button" variant="outline" size="sm" onClick={() => { setText(polished); setPolished(null); }}>Use</Button>
            <Button type="button" variant="ghost" size="sm" onClick={() => setPolished(null)}>Dismiss</Button>
          </div>
          <p className="slk-polished__text">{polished}</p>
        </div>
      )}
      <label className="sr-only" htmlFor={boxId}>{place}</label>
      <textarea id={boxId} className="slk-composer__box" rows={2} value={text} placeholder={place} onChange={event => setText(event.target.value)}
        onKeyDown={event => { if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) { event.preventDefault(); send(); } }} />
      {(error ?? failed?.error) != null && <p className="slk-error is-inline" role="alert">{error ?? `Couldn’t send. ${failed?.error ?? ''}`}</p>}
      <div className="slk-line">
        <Button type="button" size="sm" disabled={text.trim() === ''} onClick={send}>Send</Button>
        <Button type="button" variant="ghost" size="sm" disabled={text.trim() === '' || polishing || conversationTs === null} onClick={() => void polish()}>
          {polishing ? <LoaderCircle className="sh-spinner is-spinning" aria-hidden="true" /> : <Sparkles className="slk-ai" aria-hidden="true" />}Polish
        </Button>
        <span className="slk-grow" />
        {sentUsingClaude && <span className="slk-cap" title="Slack adds this line under every message sent from Shifting">Slack adds “Sent using Claude”</span>}
      </div>
    </div>
  );
}

