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
import { CornerDownRight, Lock, MessageSquareText, X } from 'lucide-react';
import AddWork from '../agents/AddWork';
import DefaultAutomation from '../agents/DefaultAutomation';
import RoleModel from '../agents/RoleModel';
import { SharePanel, ShareButton, sharedIds } from '../agents/SharedTalk';
import Composer, { StopButton } from '../Composer';
import { ContextChip } from '../ContextChip';
import { ASSISTANT, askText, namedFirst, talkAgentOf, useAsk, withoutName } from '../home/askInCard';
import { askDraft, focusComposer, keepDraft, returnWords, useAskDraft, useShownTarget, type AskTarget } from '../home/askTarget';
import { usePickedDraft } from '../agents/usePickedDraft';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { IconButton } from '../cards/Card';
import '../css/assistant.css';

/**
 * The input of the card on Home's screen, or of the comment open in it: its words go to the card's own answerer or an agent picked or
 * named first. A new conversation starts in the bar at the top, so with no card on screen there is nothing here.
 */
export default function HomeComposer() {
  const { enabled } = useAsk();
  const target = useShownTarget();
  // Home unmounts when left, so its composer takes the caret on every return to Home.
  const caret = useRef(true);
  if (target === null || (!enabled && target.comment === undefined)) return null;
  // Each card and comment has a box of its own, so words still being typed or spoken can never end up in another's.
  return <AskBox key={target.id} target={target} caret={caret} />;
}

function AskBox({ target, caret }: {
  target: AskTarget;
  /** Whether the box before this one had the caret, with nothing typed. */
  caret: RefObject<boolean>;
}) {
  const ask = useAsk();
  const { id } = target;
  const draft = useAskDraft(id);
  const [sharing, setSharing] = useState(false);
  const [dictating, setDictating] = useState(false);
  const input = useRef<HTMLTextAreaElement>(null);
  // A card's buttons on Home stop just above this box, however tall its words make it.
  const root = useRef<HTMLDivElement>(null);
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
    // A tab can reveal the first card after Home mounts. Keep arrow navigation on that tab.
    if (caret.current && !document.activeElement?.matches('.home-top [role="tab"]')) box?.focus({ preventScroll: true });
    return () => { caret.current = document.activeElement === box && askDraft(id).text === ''; };
  }, [caret, id]);
  const holds = draft.text.trim() !== '' || draft.line !== '' || dictating;
  const { write } = ask;
  useEffect(() => {
    if (!holds) return;
    write(id);
    return () => write(null);
  }, [holds, id, write]);

  const { about } = target;
  // On an open comment there is only its private talk.
  const secret = target.comment !== undefined;
  const picks = usePickedDraft(draft.text, text => keepDraft(id, { text }), input);
  const agents = target.agents;
  const suggestions = useTaskSuggestions({ draft: picks.text, onDraftChange: picks.change, inputRef: input, disabled: target.busy, backport: false, artifacts: false,
    agents: agents.map(agent => ({ name: agent.mention, detail: agent.detail, icon: agent.who.icon })) });

  // An agent named first answers in place of the one picked.
  const named = namedFirst(draft.text);
  const picked = agents.find(agent => agent.mention === (named ?? draft.to)) ?? null;
  const first = target.answerer;
  const who = picked?.who ?? first;
  // On a comment, the agent that answers is one of those to pick.
  const people = agents.some(agent => agent.who === first) ? agents : [{ mention: null, who: first, detail: `Ask the ${first.name}` }, ...agents];
  const asked = talkAgentOf(who);
  const offer = target.sharing?.offers.find(each => each.to === asked) ?? null;
  const startsReview = asked === 'REVIEWER' && target.sharing?.startsReview === true;
  const send = (text: string) => {
    const words = text.trim();
    if (words === '' || target.busy) return;
    // The card, the words and who they go to are settled here: nothing that changes meanwhile sends them elsewhere.
    const { line, alone } = draft;
    const shared = alone ? [] : sharedIds(offer);
    setSharing(false);
    keepDraft(id, { text: '', line: '', alone: false });
    ask.enter(id);
    void target.onSend(askText(words, picked?.mention ?? null, line), shared).then(sent => { if (!sent) returnWords(id, words, line, alone); });
  };
  const placeholder = `Ask the ${who === ASSISTANT ? who.name : who.name.toLowerCase()}${secret ? ', or say how to change the words' : ` about ${about.label}`}`;
  const stop = draft.text.trim() === '' ? target.onStop : undefined;
  return (
    <div ref={root} className="assistant-home" data-ask={id}
      onKeyDown={event => {
        if (event.defaultPrevented || event.key !== 'Escape' || !sharing) return;
        event.preventDefault();
        setSharing(false);
      }}>
      <div className="assistant-home__box">
        <Composer {...suggestions.inputProps} variant="fat" inputRef={input} aria-label={placeholder} placeholder={placeholder}
          value={picks.text} inlineHighlights={picks.highlights} maxLength={16 * 1024} busy={target.busy} onDictating={setDictating}
          onSubmit={() => send(draft.text)} submitEnabled={draft.text.trim() !== '' && !target.busy} showSubmit={stop === undefined}
          header={<>
            {!secret && <div className="ctx-chips"><ContextChip icon={<MessageSquareText size={14} aria-hidden="true" />} name={`About ${about.label}`} title={`About ${about.tip}`} /></div>}
            {draft.line !== '' && <AskedLine text={draft.line} label="Ask about the whole card" onRemove={() => { keepDraft(id, { line: '' }); focusComposer(); }} />}
            {suggestions.list}
            {target.header}
          </>}
          notice={(startsReview || target.error !== null) && <>
            {startsReview && <p className="home-ask__fresh" role="status">Starts a new review. The talk is not included.</p>}
            {target.error !== null && <p className="assistant-error" role="alert">{target.error}</p>}
          </>}
          onKeyDown={event => {
            if (picks.keyDown(event)) return;
            suggestions.inputProps.onKeyDown?.(event);
          }}
          submitLabel={secret ? 'Send privately' : `Send to the ${who.name}`} submitTitle="Send (Enter) · Shift+Enter for a new line"
          trailingActions={stop !== undefined && <StopButton variant="fat" label="Stop this reply" onStop={stop} />}
          // A comment's talk is private and starts nothing, so it has no automation to choose.
          under={secret
            ? <span className="home-ask__private" title="Only you and the agent you ask see this. Nothing here is posted."><Lock size={14} aria-hidden="true" />Private</span>
            : <DefaultAutomation />}
          end={<RoleModel key={asked} type={asked === 'REVIEWER' ? 'REVIEW' : 'DEVELOPMENT'} />}>
          <AddWork draft={picks.text} inputRef={input} onDraftChange={picks.change} disabled={target.busy} />
          <div className="home-ask__people" role="group" aria-label="Who to ask">
            {people.map(({ mention, who: person, detail }) => (
              <button key={person.name} type="button" className={`agt-compose__chip is-${person.tone}`} aria-pressed={person === who} title={detail}
                onClick={() => { keepDraft(id, { to: mention, text: named === null ? draft.text : withoutName(draft.text) }); focusComposer(); }}>
                <person.icon size={16} aria-hidden="true" />{person.name}
              </button>
            ))}
          </div>
          {offer !== null && <ShareButton offer={offer} off={draft.alone} open={sharing} onToggle={() => setSharing(now => !now)} />}
        </Composer>
        {sharing && offer !== null && offer.messages.length > 0
          && <SharePanel offer={offer} off={draft.alone} onOff={alone => keepDraft(id, { alone })} onClose={() => setSharing(false)} />}
      </div>
    </div>
  );
}

/** The line of the card that the words are about, over the draft. */
function AskedLine({ text, label, onRemove }: { text: string; label: string; onRemove: () => void }) {
  return (
    <div className="home-ask__line">
      <CornerDownRight size={16} aria-hidden="true" /><span title={text}>{text}</span>
      <IconButton label={label} title={label} onClick={onRemove}><X size={14} aria-hidden="true" /></IconButton>
    </div>
  );
}
