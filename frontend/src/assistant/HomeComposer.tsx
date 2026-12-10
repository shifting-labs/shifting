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
import { useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { createPortal } from 'react-dom';
import { ArrowUp, CornerDownRight, History, LoaderCircle, Lock, MessageSquare, Plus, Rocket, SlidersHorizontal, SquarePen, X } from 'lucide-react';
import { SharePanel, ShareButton, sharedIds } from '../agents/SharedTalk';
import Composer from '../Composer';
import { ASSISTANT, askText, namedFirst, talkAgentOf, useAsk, withoutName } from '../home/askInCard';
import { NEW_ASK, askDraft, focusComposer, keepDraft, returnWords, slideMoved, useAskDraft, useShownPlace, useShownTarget, type AskTarget } from '../home/askTarget';
import { usePickedDraft } from '../agents/usePickedDraft';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { settingsRoute } from '../settings/routes';
import { IconButton } from '../cards/Card';
import { clockTime } from '../home/today';
import type { AssistantSummaryDto } from '../types';
import { CONVERSATIONS_EVENT, SUGGESTION, localDay, newShortcut, openAssistant, takesSuggestion } from './model';
import '../css/assistant.css';

const ASYNC_KEY = 'shifting.assistant.async';
const WEEK_MS = 7 * 24 * 60 * 60 * 1000;

/** New conversations run in the background unless the user turned that off. */
function storedAsync(): boolean {
  try { return window.localStorage.getItem(ASYNC_KEY) !== 'false'; }
  catch { return true; }
}

/** When a conversation last moved: the time today, the weekday this week, the date before that. */
export function conversationWhen(at: string, now = Date.now()): string {
  const time = Date.parse(at);
  if (localDay(time) === localDay(now)) return clockTime(at);
  return new Date(time).toLocaleDateString('en-US', now - time < WEEK_MS ? { weekday: 'short' } : { month: 'short', day: 'numeric' });
}

/** The Assistant's latest conversations: read once, then as the Assistant reads them. */
function useConversations(): AssistantSummaryDto[] {
  const [conversations, setConversations] = useState<AssistantSummaryDto[]>([]);
  useEffect(() => {
    let current = true;
    void Promise.resolve().then(() => window.bridge.listAssistantConversations()).then(read => { if (current) setConversations(read); }, () => undefined);
    const update = (event: Event) => setConversations((event as CustomEvent<AssistantSummaryDto[]>).detail);
    window.addEventListener(CONVERSATIONS_EVENT, update);
    return () => {
      current = false;
      window.removeEventListener(CONVERSATIONS_EVENT, update);
    };
  }, []);
  return conversations;
}

function ConversationIcon({ conversation }: { conversation: AssistantSummaryDto }) {
  return conversation.running
    ? <LoaderCircle size={14} className="assistant-home__spin" aria-label="Working" />
    : <MessageSquare size={14} className="assistant-home__answered" aria-hidden="true" />;
}

/**
 * Home's one composer. It asks about the card on screen until its About tag is removed; without one, each send starts a conversation,
 * which runs in the background or opens in the Assistant's window. In a conversation shown in place of the cards, it goes on with it.
 */
export default function HomeComposer() {
  const { enabled, alone } = useAsk();
  const shown = useShownTarget();
  // A conversation is about no card, so it has nothing to leave out.
  const target = shown !== null && (!alone || shown.about === null || !enabled) ? shown : null;
  const [background, setBackground] = useState(storedAsync);
  const conversations = useConversations();
  // Home unmounts when left, so its composer takes the caret on every return to Home.
  const caret = useRef(true);
  // Under the comment it asks about, when the comment has a place for it; else at the bottom of Home.
  const dock = useShownPlace('composer');
  if (!enabled && target?.comment === undefined) return null;
  const id = target?.id ?? NEW_ASK;
  // Each card, comment and conversation has a box of its own, so words still being typed or spoken can never end up in another's.
  const box = <AskBox key={id} id={id} target={target} left={target === null ? shown : null} caret={caret} conversations={conversations}
    background={background} onBackground={() => setBackground(value => {
      try { window.localStorage.setItem(ASYNC_KEY, String(!value)); }
      catch { /* The switch still works for this visit. */ }
      return !value;
    })} />;
  return dock === null || target?.comment === undefined ? box : createPortal(box, dock);
}

function AskBox({ id, target, left, caret, conversations, background, onBackground }: {
  id: string;
  /** What it asks about; null for a conversation not started yet. */
  target: AskTarget | null;
  /** The card on screen that a new conversation leaves out. */
  left: AskTarget | null;
  /** Whether the box before this one had the caret, with nothing typed. */
  caret: RefObject<boolean>;
  conversations: AssistantSummaryDto[];
  background: boolean;
  onBackground: () => void;
}) {
  const ask = useAsk();
  const { enabled, setAlone, write } = ask;
  const draft = useAskDraft(id);
  const [open, setOpen] = useState<'options' | 'history' | null>(null);
  const [sharing, setSharing] = useState(false);
  const [dictating, setDictating] = useState(false);
  // Home puts the caret here by itself, so only a click offers the quick questions.
  const [clicked, setClicked] = useState(false);
  const input = useRef<HTMLTextAreaElement>(null);
  // A card's buttons on Home stop just above this box, however tall its words make it.
  const root = useRef<HTMLDivElement>(null);
  // A box that lands somewhere new, such as under the comment Reply was clicked on, slides there from where the last one was.
  useLayoutEffect(() => slideMoved(root.current), []);
  useEffect(() => {
    const box = root.current;
    const column = box?.parentElement;
    if (box == null || column == null) return;
    const sized = new ResizeObserver(() => column.style.setProperty('--home-composer', `${box.offsetHeight}px`));
    sized.observe(box);
    return () => { sized.disconnect(); column.style.removeProperty('--home-composer'); };
  }, []);
  // With words in the box, the caret stays behind: what is typed next belongs with them, not with another card. Keeping it never moves
  // the page under a card taller than the window.
  useLayoutEffect(() => {
    const box = input.current;
    if (caret.current) box?.focus({ preventScroll: true });
    return () => { caret.current = document.activeElement === box && askDraft(id).text === ''; };
  }, [caret, id]);
  const holds = draft.text.trim() !== '' || draft.line !== '' || dictating;
  useEffect(() => {
    if (!holds) return;
    write(id);
    return () => write(null);
  }, [holds, id, write]);
  // A card that arrives must not take the place of a new conversation's words.
  const starting = target === null && holds;
  useLayoutEffect(() => { if (starting) setAlone(true); }, [starting, setAlone]);

  const about = target?.about ?? null;
  // On an open comment there is only its private talk.
  const secret = target?.comment !== undefined;
  const picks = usePickedDraft(draft.text, text => keepDraft(id, { text }), input);
  const agents = target?.agents ?? [];
  const suggestions = useTaskSuggestions({ draft: picks.text, onDraftChange: picks.change, inputRef: input, disabled: target?.busy === true, backport: false, artifacts: false,
    ...about === null ? { onPick: picks.pick, repository: { preferred: null } }
      : { agents: agents.map(agent => ({ name: agent.mention, detail: agent.detail, icon: agent.who.icon })) } });

  // An agent named first answers in place of the one picked.
  const named = namedFirst(draft.text);
  const picked = agents.find(agent => agent.mention === (named ?? draft.to)) ?? null;
  const first = target?.answerer ?? ASSISTANT;
  const who = picked?.who ?? first;
  // On a comment, the agent that answers is one of those to pick.
  const people = agents.some(agent => agent.who === first) ? agents : [{ mention: null, who: first, detail: `Ask the ${first.name}` }, ...agents];
  const asked = talkAgentOf(who);
  const offer = target?.sharing?.offers.find(each => each.to === asked) ?? null;
  const startsReview = asked === 'REVIEWER' && target?.sharing?.startsReview === true;
  const send = (text: string) => {
    const words = text.trim();
    if (words === '' || target?.busy === true) return;
    setClicked(false);
    if (target === null) {
      const conversation = crypto.randomUUID();
      keepDraft(id, { text: '' });
      openAssistant({ message: words, conversation, quiet: background });
      return;
    }
    // The card, the words and who they go to are settled here: nothing that changes meanwhile sends them elsewhere.
    const { line, alone } = draft;
    const shared = alone ? [] : sharedIds(offer);
    setSharing(false);
    keepDraft(id, { text: '', line: '', alone: false });
    if (about !== null) ask.enter(id);
    void target.onSend(askText(words, picked?.mention ?? null, line), shared).then(sent => { if (!sent) returnWords(id, words, line, alone); });
  };
  const fresh = () => {
    setOpen(null);
    if (ask.chatting || secret) ask.leave();
    setAlone(true);
    focusComposer();
  };
  const show = (conversation: string) => {
    setOpen(null);
    openAssistant({ conversation, inCard: true });
    ask.chat();
    focusComposer();
  };
  const settings = (section: 'rules' | 'features') => { window.location.hash = settingsRoute(section); };
  const placeholder = target === null ? SUGGESTION
    : about === null ? 'Continue this conversation'
      : `Ask the ${who === ASSISTANT ? who.name : who.name.toLowerCase()}${target.comment === undefined ? ` about ${about.label}` : ', or say how to change the words'}`;
  const today = localDay(Date.now());
  const groups = [
    { label: 'Today', items: conversations.filter(each => localDay(each.updatedAt) === today) },
    { label: 'Earlier', items: conversations.filter(each => localDay(each.updatedAt) !== today) },
  ].filter(group => group.items.length > 0);
  // They are for the card's own answerer: with another agent picked they would go to it, and could even start a review.
  const quick = clicked && picked === null && draft.text === '' && draft.line === '' ? target?.quick ?? [] : [];
  const stop = draft.text.trim() === '' ? target?.onStop : undefined;
  return (
    <div ref={root} className="assistant-home" data-ask={id}
      onKeyDown={event => {
        if (event.defaultPrevented) return;
        if (event.key === 'Escape' && (open !== null || sharing)) {
          event.preventDefault();
          setOpen(null);
          setSharing(false);
        }
        else if (enabled && newShortcut(event)) {
          event.preventDefault();
          fresh();
        }
      }}>
      <div className="assistant-home__box"
        onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setClicked(false); }}
        onMouseDown={event => {
          if (!(event.target instanceof Element) || event.target.closest('button, a, input, [role="dialog"]') !== null) return;
          setClicked(true);
          // Anywhere in the box but its own controls puts the caret in the draft.
          if (event.target.closest('textarea') !== null) return;
          event.preventDefault();
          input.current?.focus();
        }}>
        <Composer {...suggestions.inputProps} inputRef={input} aria-label={target === null ? 'Message the Assistant' : placeholder} placeholder={placeholder}
          value={picks.text} inlineHighlights={picks.highlights} maxLength={16 * 1024} rows={2} busy={target?.busy} onDictating={setDictating}
          onSubmit={() => send(draft.text)} submitEnabled={draft.text.trim() !== '' && target?.busy !== true} showSubmit={stop === undefined}
          header={<>
            {draft.line !== '' && <AskedLine text={draft.line} label="Ask about the whole card" onRemove={() => { keepDraft(id, { line: '' }); focusComposer(); }} />}
            {suggestions.list}
            {target?.header}
          </>}
          notice={<>
            {quick.length > 0 && <div className="home-ask__quick">
              {quick.map(question => <button key={question} type="button" onMouseDown={event => event.preventDefault()} onClick={() => send(question)}>{question}</button>)}
            </div>}
            {startsReview && <p className="home-ask__fresh" role="status">Starts a new review. The talk is not included.</p>}
            {target !== null && target.error !== null && <p className="assistant-error" role="alert">{target.error}</p>}
          </>}
          onKeyDown={event => {
            if (picks.keyDown(event)) return;
            suggestions.inputProps.onKeyDown?.(event);
            if (event.defaultPrevented || target !== null || !takesSuggestion(event, draft.text)) return;
            event.preventDefault();
            keepDraft(id, { text: SUGGESTION });
          }}
          submitLabel={secret ? 'Send privately' : `Send to the ${who.name}`} submitTitle="Send (Enter) · Shift+Enter for a new line" submitContent={<ArrowUp size={16} aria-hidden="true" />}
          trailingActions={stop !== undefined && <button type="button" className="agt-send is-stop" aria-label="Stop this reply" title="Stop this reply" onClick={stop}>
            <span className="agt-stop-square" aria-hidden="true" />
          </button>}>
          {enabled && !secret && <IconButton label="Options" title="Options" tone={open === 'options' ? 'selected' : undefined} pressed={open === 'options'}
            onClick={() => setOpen(now => now === 'options' ? null : 'options')}><SlidersHorizontal size={16} aria-hidden="true" /></IconButton>}
          {enabled && target === null && <IconButton label="Run in the background" tone={background ? 'active' : undefined} pressed={background} onClick={onBackground}
            title={background ? 'In the background: Send starts the work and you stay here. Questions arrive in Decide, finished work in Finished'
              : 'Send opens the conversation in the Assistant. Click to run new conversations in the background'}>
            <Rocket size={16} aria-hidden="true" />
          </IconButton>}
          <div className="home-ask__people" role="group" aria-label="Who to ask">
            {people.map(({ mention, who: person, detail }) => (
              <button key={person.name} type="button" className={`home-ask__person is-${person.tone}${person === who ? ' is-on' : ''}`} aria-pressed={person === who} title={detail}
                onClick={() => { keepDraft(id, { to: mention, text: named === null ? draft.text : withoutName(draft.text) }); focusComposer(); }}>
                <person.icon size={16} aria-hidden="true" />{person.name}
              </button>
            ))}
          </div>
          <span className="assistant-spacer" />
          {offer !== null && <ShareButton offer={offer} off={draft.alone} open={sharing} onToggle={() => setSharing(now => !now)} />}
          {secret && <span className="home-ask__private" title="Only you and the agent you ask see this. Nothing here is posted."><Lock size={14} aria-hidden="true" />Private</span>}
          {about !== null && !secret && (enabled
            ? <button type="button" className="home-ask__about" title={`About ${about.tip}. Remove this to start a new conversation`} onClick={() => { setAlone(true); focusComposer(); }}>
              <span>About {about.label}</span><X size={14} aria-hidden="true" />
            </button>
            : <span className="home-ask__about" title={about.tip}><span>About {about.label}</span></span>)}
          {left !== null && left.about !== null && (
            <button type="button" className="home-ask__about is-off" title={`Ask about ${left.about.tip}`} onClick={() => { setAlone(false); focusComposer(); }}>
              <Plus size={14} aria-hidden="true" /><span>About {left.about.label}</span>
            </button>
          )}
          {enabled && !secret && <IconButton label="Conversations" title="Past conversations" tone={open === 'history' ? 'selected' : undefined} pressed={open === 'history'}
            onClick={() => setOpen(now => now === 'history' ? null : 'history')}><History size={16} aria-hidden="true" /></IconButton>}
        </Composer>
        {sharing && offer !== null && offer.messages.length > 0
          && <SharePanel offer={offer} off={draft.alone} onOff={alone => keepDraft(id, { alone })} onClose={() => setSharing(false)} />}
        {open !== null && <button type="button" className="assistant-home__away" tabIndex={-1} aria-label="Close" onClick={() => setOpen(null)} />}
        {open === 'options' && (
          <div ref={reveal} className="assistant-home__history home-ask__options" role="dialog" aria-label="Options">
            <button type="button" className="assistant-home__item" onClick={() => settings('rules')}><span className="assistant-home__item-title">Rules</span></button>
            <button type="button" className="assistant-home__item" onClick={() => settings('features')}><span className="assistant-home__item-title">Assistant settings</span></button>
          </div>
        )}
        {open === 'history' && (
          <div ref={reveal} className="assistant-home__history" role="dialog" aria-label="Conversations">
            <button type="button" className="assistant-home__item" onClick={fresh}>
              <SquarePen size={14} className="assistant-home__answered" aria-hidden="true" />
              <span className="assistant-home__item-title">New conversation</span><span className="assistant-home__when">⌘N</span>
            </button>
            {groups.map(group => (
              <div key={group.label} role="group" aria-label={group.label}>
                <div className="assistant-home__group">{group.label}</div>
                {group.items.map(each => (
                  <button key={each.id} type="button" className="assistant-home__item" title={each.title} onClick={() => show(each.id)}>
                    <ConversationIcon conversation={each} />
                    <span className="assistant-home__item-title">{each.title}</span>
                    <span className="assistant-home__when">{conversationWhen(each.updatedAt)}</span>
                  </button>
                ))}
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

/** A menu opened low in a short window scrolls into view. */
const reveal = (menu: HTMLElement | null) => menu?.scrollIntoView({ block: 'nearest' });

/** The line of the card that the words are about, over the draft. */
function AskedLine({ text, label, onRemove }: { text: string; label: string; onRemove: () => void }) {
  return (
    <div className="home-ask__line">
      <CornerDownRight size={16} aria-hidden="true" /><span title={text}>{text}</span>
      <IconButton label={label} title={label} onClick={onRemove}><X size={14} aria-hidden="true" /></IconButton>
    </div>
  );
}
