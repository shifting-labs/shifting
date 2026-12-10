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
import { useLayoutEffect, useRef, useState, type ReactNode, type Ref, type RefObject, type TextareaHTMLAttributes } from 'react';
import { X } from 'lucide-react';

export type ComposerProps = Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'children' | 'className' | 'onSubmit'> & {
  className?: string;
  inputRef?: Ref<HTMLTextAreaElement>;
  header?: ReactNode;
  notice?: ReactNode;
  children?: ReactNode;
  trailingActions?: ReactNode;
  busy?: boolean;
  onSubmit: () => void;
  submitEnabled: boolean;
  showSubmit?: boolean;
  submitLabel?: string;
  submitTitle?: string;
  submitContent?: ReactNode;
  submitShortcut?: 'enter' | 'mod-enter';
  /** Colors host-owned references without changing native textarea editing or layout; overlapping or out-of-range ones are left plain. */
  inlineHighlights?: InlineHighlight[];
};

export type InlineHighlight = { start: number; end: number; className: string; title?: string; link?: { href: string; title: string; onOpen: () => void } };

/**
 * Times the border light's corners by the card's sides, so it keeps one pace around a card of any shape.
 * The stylesheet's own corner times only suit the usual card.
 */
function useEvenLight(light: RefObject<HTMLElement | null>): void {
  useLayoutEffect(() => {
    const element = light.current;
    if (element === null) return;
    const retime = () => {
      const { offsetWidth: width, offsetHeight: height } = element;
      if (width === 0 || height === 0) return;
      const top = width / (2 * (width + height));
      const corners = [[0, 0, 0], [width, 0, top], [width, height, 0.5], [0, height, 0.5 + top], [0, 0, 1]]
        .map(([x, y, offset]) => ({ transform: `translate(${x}px, ${y}px)`, offset }));
      for (const animation of element.getAnimations({ subtree: true })) {
        if (animation.effect instanceof KeyframeEffect) animation.effect.setKeyframes(corners);
      }
    };
    // A stylesheet change that restarts the light brings back the stylesheet's corner times.
    element.addEventListener('animationstart', retime);
    const resized = new ResizeObserver(retime);
    resized.observe(element);
    return () => {
      element.removeEventListener('animationstart', retime);
      resized.disconnect();
    };
  }, [light]);
}

/** Shared message entry, keyboard submission and controls; hosts own drafts and delivery. */
export default function Composer({
  className = '', inputRef, header, notice, children, trailingActions, busy = false,
  onSubmit, submitEnabled, showSubmit = true, submitLabel = 'Send message', submitTitle = submitLabel,
  submitContent, submitShortcut = 'enter', inlineHighlights = [], onKeyDown, onCompositionStart, onCompositionEnd, onChange, onScroll, rows = 1, ...input
}: ComposerProps) {
  const composing = useRef(false);
  const highlights = useRef<HTMLDivElement>(null);
  const light = useRef<HTMLSpanElement>(null);
  useEvenLight(light);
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
  return <div className={`agt-compose ${className}`.trim()} aria-busy={busy}>
    <span ref={light} className="agt-compose__streamer" aria-hidden="true" />
    {header}
    <div className={`agt-compose__field${parts.length > 1 || highlighted.length > 0 ? ' has-keywords' : ''}`}>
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
    </div>
    {notice}
    {(children || showSubmit || trailingActions) && <div className="agt-compose__row">
      {children}
      {showSubmit && <button type="button" className={`agt-send${submitContent === undefined ? '' : ' is-label'}`}
        aria-label={submitLabel} title={submitTitle} disabled={!submitEnabled} onClick={submit}>{submitContent ?? '↑'}</button>}
      {trailingActions}
    </div>}
  </div>;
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
