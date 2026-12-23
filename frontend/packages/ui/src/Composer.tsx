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
import { useRef, useState, type MouseEvent, type ReactNode, type Ref, type TextareaHTMLAttributes } from 'react';
import { ArrowUp, X } from 'lucide-react';
import './composer.css';

export type ComposerProps = Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'children' | 'className' | 'onSubmit'> & {
  /** Thin answers something on the page: Send at the end of its line, every other button under it. Fat starts something: its box also holds what acts on the message. */
  variant: 'thin' | 'fat';
  className?: string;
  inputRef?: Ref<HTMLTextAreaElement>;
  /** Where the words go and as whom, over a composer that posts outside Shifting. */
  destination?: ReactNode;
  /** What goes with the words, over them in the box. */
  header?: ReactNode;
  notice?: ReactNode;
  /** The + at the left end of a thin composer's line; a fat one's is the first of its buttons. */
  add?: ReactNode;
  /** Who answers, in a thin composer's line before Send. The mic and Stop then sit in the line too, so nothing has to go under it. */
  who?: ReactNode;
  /** The buttons: in a fat box, or under a thin one's line. */
  children?: ReactNode;
  /** Under a fat box: where the message runs. */
  under?: ReactNode;
  /** The right end of the buttons under the box or line: where to go, or what the agent runs on. */
  end?: ReactNode;
  mic?: ReactNode;
  /** Beside a fat box's arrow, or first under a thin line, such as Stop while a reply is written. */
  trailingActions?: ReactNode;
  busy?: boolean;
  onSubmit: () => void;
  submitEnabled: boolean;
  showSubmit?: boolean;
  submitLabel?: string;
  submitTitle?: string;
  /** Words for a thin composer's Send in place of its arrow; a fat one always shows the arrow. */
  submitContent?: ReactNode;
  submitShortcut?: 'enter' | 'mod-enter';
  /** Colors host-owned references without changing native textarea editing or layout; overlapping or out-of-range ones are left plain. */
  inlineHighlights?: InlineHighlight[];
};

export type InlineHighlight = { start: number; end: number; className: string; title?: string; link?: { href: string; title: string; onOpen: () => void } };

/** Shared message entry, keyboard submission and controls; hosts own drafts and delivery. */
export default function Composer({
  variant, className = '', inputRef, destination, header, notice, add, who, children, under, end, mic, trailingActions, busy = false,
  onSubmit, submitEnabled, showSubmit = true, submitLabel = 'Send message', submitTitle = submitLabel,
  submitContent, submitShortcut = 'enter', inlineHighlights = [], onKeyDown, onCompositionStart, onCompositionEnd, onChange, onScroll, rows = 1, ...input
}: ComposerProps) {
  const composing = useRef(false);
  const highlights = useRef<HTMLDivElement>(null);
  const [draft, setDraft] = useState(input.defaultValue ?? '');
  const text = String(input.value ?? draft);
  const parts = text.split(/((?<![\p{L}\p{N}_@])@[\p{L}\p{N}_-]+)/gu);
  const highlighted = [...inlineHighlights].sort((a, b) => a.start - b.start)
    .filter((each, index, all) => each.start >= 0 && each.end <= text.length && each.end > each.start && (index === 0 || each.start >= all[index - 1].end));
  const linked = highlighted.some(each => each.link !== undefined);
  const keywords = (value: string) => value.split(/((?<![\p{L}\p{N}_@])@[\p{L}\p{N}_-]+)/gu)
    .map((part, index) => index % 2 === 1 ? <span className="agt-compose__keyword" key={index}>{part}</span> : part);
  const segments: ReactNode[] = [];
  let at = 0;
  for (const each of highlighted) {
    segments.push(<span key={`plain-${each.start}`} aria-hidden="true">{keywords(text.slice(at, each.start))}</span>);
    const shown = text.slice(each.start, each.end);
    const link = each.link;
    segments.push(link === undefined ? <span key={each.start} className={each.className} title={each.title}>{shown}</span>
      : <a key={each.start} className={each.className} href={link.href} title={link.title} aria-label={link.title}
        onClick={event => { event.preventDefault(); link.onOpen(); }}>{shown}</a>);
    at = each.end;
  }
  const submit = () => { if (submitEnabled) onSubmit(); };
  const worded = variant === 'thin' && submitContent !== undefined;
  const send = showSubmit && <button type="button" className={`agt-send${worded ? ' is-label' : ''}`} aria-label={submitLabel} title={submitTitle}
    disabled={!submitEnabled} onClick={submit}>
    {worded ? submitContent : <ArrowUp size={16} aria-hidden="true" />}
  </button>;
  const inLine = variant === 'thin' && Boolean(who);
  return <div className={`agt-compose is-${variant} ${className}`.trim()} aria-busy={busy}>
    {destination && <div className="agt-compose__to">{destination}</div>}
    <div className="agt-compose__box" onMouseDown={toField}>
      {header}
      <div className={`agt-compose__field${parts.length > 1 || highlighted.length > 0 ? ' has-keywords' : ''}`}>
        {add && <div className="agt-compose__add">{add}</div>}
        <div ref={highlights} className="agt-compose__highlights" aria-hidden={linked ? undefined : true} style={input.style}>
          {highlighted.length > 0 ? <>{segments}<span aria-hidden="true">{keywords(text.slice(at))}{'\n'}</span></> : <>{keywords(text)}{'\n'}</>}
        </div>
        <textarea {...input} ref={inputRef} className="agt-compose__input" rows={rows}
          onChange={event => {
            if (input.value === undefined) setDraft(event.currentTarget.value);
            onChange?.(event);
          }}
          onScroll={event => {
            if (highlights.current) {
              highlights.current.scrollTop = event.currentTarget.scrollTop;
              highlights.current.scrollLeft = event.currentTarget.scrollLeft;
            }
            onScroll?.(event);
          }}
          onCompositionStart={event => { composing.current = true; onCompositionStart?.(event); }}
          onCompositionEnd={event => { composing.current = false; onCompositionEnd?.(event); }}
          onKeyDown={event => {
            if (event.nativeEvent.isComposing || composing.current || event.keyCode === 229) return;
            onKeyDown?.(event);
            const field = event.currentTarget;
            if (!event.defaultPrevented && event.key === 'ArrowRight' && !event.shiftKey && !event.altKey && !event.ctrlKey && !event.metaKey
              && !field.readOnly && field.placeholder !== '' && field.value.trim() === '') {
              // As a shell takes its suggestion: → in an empty field types the hint; inserting as typing keeps the host's onChange and undo.
              event.preventDefault();
              field.select();
              field.ownerDocument.execCommand('insertText', false, field.placeholder.replace(/…$/, ''));
              return;
            }
            if (event.defaultPrevented || event.key !== 'Enter' || event.shiftKey
              || (submitShortcut === 'mod-enter' && !event.metaKey && !event.ctrlKey)) return;
            event.preventDefault();
            submit();
          }} />
        {variant === 'thin' && (inLine || send) && <div className="agt-compose__send">{inLine && <>{who}{mic}{trailingActions}</>}{send}</div>}
      </div>
      {variant === 'fat' && <div className="agt-compose__row">{children}<div className="agt-compose__end">{mic}{send}{trailingActions}</div></div>}
    </div>
    {notice}
    {variant === 'thin'
      ? (children || end || (!inLine && (trailingActions || mic))) && <div className="agt-compose__row">{!inLine && trailingActions}{children}
        {(end || (!inLine && mic)) && <div className="agt-compose__end">{end}{!inLine && mic}</div>}</div>
      : (under || end) && <div className="agt-compose__under">{under}{end && <div className="agt-compose__end">{end}</div>}</div>}
  </div>;
}

/** A press anywhere in a composer's box but on its own controls puts the caret in the words. */
function toField(event: MouseEvent<HTMLDivElement>): void {
  if (!(event.target instanceof Element) || event.target.closest('button, a, input, select, textarea, [role="dialog"], [role="listbox"]') !== null) return;
  event.preventDefault();
  event.currentTarget.querySelector('textarea')?.focus();
}

/** The thin composer around a host's own textarea, whose class is `agt-compose__input`, such as one with Markdown or people to mention. */
export function ThinComposer({ className = '', destination, field, notice, end, children }: {
  className?: string;
  destination?: ReactNode;
  field: ReactNode;
  notice?: ReactNode;
  end?: ReactNode;
  children: ReactNode;
}) {
  return <div className={`agt-compose is-thin ${className}`.trim()}>
    {destination && <div className="agt-compose__to">{destination}</div>}
    <div className="agt-compose__box" onMouseDown={toField}>{field}</div>
    {notice}
    <div className="agt-compose__row">{children}{end && <div className="agt-compose__end">{end}</div>}</div>
  </div>;
}

/** Stops what is being written: the filled button of a fat composer, or a named one under a thin one's line. */
export function StopButton({ variant, label, title = label, disabled = false, onStop }: {
  variant: ComposerProps['variant'];
  label: string;
  title?: string;
  disabled?: boolean;
  onStop: () => void;
}) {
  return <button type="button" className={`${variant === 'fat' ? 'agt-send' : 'agt-compose__chip'} is-stop`} aria-label={label} title={title} disabled={disabled} onClick={onStop}>
    <span className="agt-stop-square" aria-hidden="true" />{variant === 'thin' && <span className="agt-compose__word is-last">Stop</span>}</button>;
}

export function ComposerAttachments({ items, disabled, onRemove }: {
  items: { id: string; name: string; preview: ReactNode }[];
  disabled: boolean;
  onRemove?: (id: string) => void;
}) {
  return items.length === 0 ? null : <div className="agt-drafts" aria-label="Images to send">
    {items.map(item => <span className="agt-draft" key={item.id}>
      {item.preview}
      <button type="button" className="agt-draft__remove" aria-label={`Remove image ${item.name}`}
        disabled={disabled || onRemove === undefined} onClick={() => onRemove?.(item.id)}><X aria-hidden="true" /></button>
    </span>)}
  </div>;
}
