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
import { useEffect, useRef, useState } from 'react';
import { MessagesSquare } from 'lucide-react';
import { commentSummaryText, type SharedMessageDto, type TalkAgent, type TalkOfferDto, type TalkShareDto } from './discussions/contracts';
import '../css/shared-talk.css';

export const AGENT_NAMES: Record<TalkAgent, string> = { DEVELOPER: 'Dev agent', REVIEWER: 'Reviewer' };
const OTHER: Record<TalkAgent, TalkAgent> = { DEVELOPER: 'REVIEWER', REVIEWER: 'DEVELOPER' };
const inWords = (agent: TalkAgent): string => AGENT_NAMES[agent].toLowerCase();

/** The messages an offer shows, which are what a question shares. */
export const sharedIds = (offer: TalkOfferDto | null): string[] => offer?.messages.map(message => message.id) ?? [];

/**
 * What the next question would share, read again when `about` changes: the comment, the agent asked, or anything said. What was read
 * about another one never shows. A refused question reads it again, so the user sees what changed.
 */
export function useTalkOffer(load: (() => Promise<TalkOfferDto | null>) | undefined, about: string): { offer: TalkOfferDto | null; reread: () => void } {
  const [read, setRead] = useState<{ about: string; offer: TalkOfferDto | null }>({ about, offer: null });
  const [again, setAgain] = useState(0);
  const latest = useRef(load);
  useEffect(() => { latest.current = load; });
  const asks = load !== undefined;
  useEffect(() => {
    if (!asks) return;
    let live = true;
    void Promise.resolve().then(() => latest.current?.() ?? null).then(offer => { if (live) setRead({ about, offer }); }, () => { if (live) setRead({ about, offer: null }); });
    return () => { live = false; };
  }, [asks, about, again]);
  return { offer: asks && read.about === about ? read.offer : null, reread: () => setAgain(value => value + 1) };
}

/** Every message, word for word, with who said it. */
function SharedMessages({ from, messages }: { from: TalkAgent; messages: SharedMessageDto[] }) {
  return (
    <div className="shared-talk__list" role="list" aria-label="Messages" tabIndex={0}>
      {messages.map(message => (
        <div key={message.id} role="listitem">
          <span className="shared-talk__who">{message.author === 'USER' ? `You, to the ${inWords(from)}` : AGENT_NAMES[from]}</span>
          <span className="shared-talk__text">{commentSummaryText(message.body) ?? message.body}</span>
        </div>
      ))}
    </div>
  );
}

/** What the next question shares, beside Send. With nothing new for the agent, nothing shows. */
export function ShareButton({ offer, off, open, onToggle }: {
  offer: TalkOfferDto;
  /** The question keeps to the user's own words. */
  off: boolean;
  open: boolean;
  onToggle: () => void;
}) {
  const { to, total, messages: { length } } = offer;
  if (total === 0) return null;
  if (length === 0) {
    return <span className="shared-talk__button is-off" title={`The newest answer is too long to share, so the ${inWords(to)} gets only what you type`}>Too long to share</span>;
  }
  return (
    <button type="button" className={`shared-talk__button${off ? ' is-off' : ''}`} aria-haspopup="dialog" aria-expanded={open} onClick={onToggle}
      title={off ? `The ${inWords(to)} gets only what you type` : `The ${inWords(to)} has not seen these messages yet`}>
      <MessagesSquare size={14} aria-hidden="true" />
      {off ? 'Only my words' : length === total ? `Shares ${length} messages` : `Shares the newest ${length} of ${total}`}
    </button>
  );
}

/** The messages a question would share, with the switch for this one question. */
export function SharePanel({ offer, off, onOff, onClose }: { offer: TalkOfferDto; off: boolean; onOff: (off: boolean) => void; onClose: () => void }) {
  const panel = useRef<HTMLDivElement>(null);
  // Opened low in a short window, it scrolls into view.
  useEffect(() => { panel.current?.scrollIntoView({ block: 'nearest' }); }, []);
  const name = `${inWords(offer.to)}${offer.receiver === null ? '' : ` (${offer.receiver})`}`;
  const heading = off ? `The ${name} gets only your words, not these` : `The ${name} also gets`;
  return <>
    <button type="button" className="shared-talk__away" tabIndex={-1} aria-label="Close" onClick={onClose} />
    <div ref={panel} className={`shared-talk__panel${off ? ' is-off' : ''}`} role="dialog" aria-label={heading}
      onKeyDown={event => {
        if (event.key !== 'Escape') return;
        event.preventDefault();
        event.stopPropagation();
        onClose();
      }}>
      <p>{heading}</p>
      <SharedMessages from={OTHER[offer.to]} messages={offer.messages} />
      <div className="shared-talk__foot">
        <button type="button" role="switch" aria-checked={!off} className="shared-talk__switch" title="For this question only" onClick={() => onOff(!off)}>
          <span>Share with this question</span><span className="shared-talk__track" aria-hidden="true"><span /></span>
        </button>
      </div>
    </div>
  </>;
}

/** How many messages a question shared, which opens the copy its agent got. */
export function SharedCount({ share }: { share: TalkShareDto }) {
  const [open, setOpen] = useState(false);
  const { length } = share.messages;
  const tip = `The ${inWords(OTHER[share.from])} also got ${length} earlier messages`;
  return (
    <div className="shared-talk__sent">
      <button type="button" className="shared-talk__count" aria-expanded={open} aria-label={tip} title={tip} onClick={() => setOpen(now => !now)}>
        <MessagesSquare size={14} aria-hidden="true" />{length}
      </button>
      {open && <SharedMessages from={share.from} messages={share.messages} />}
    </div>
  );
}
