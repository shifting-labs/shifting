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
import { Fragment, type MouseEvent, type ReactNode, type RefObject, useId, useRef, useState } from 'react';
import { Eye, FileDiff, Lock, Type } from 'lucide-react';
import { ThinComposer } from '../Composer';
import MarkdownBody, { type SuggestionBase } from './MarkdownBody';
import { useMentions } from './useMentions';

export type MarkdownCommand =
  | 'heading' | 'bold' | 'italic' | 'quote' | 'code' | 'link' | 'bullet' | 'number' | 'task';

const MARKDOWN_PREFIXES: Partial<Record<MarkdownCommand, string>> = {
  heading: '### ',
  quote: '> ',
  bullet: '- ',
  number: '1. ',
  task: '- [ ] ',
};

const MARKDOWN_WRAPS: Partial<Record<MarkdownCommand, string>> = {
  bold: '**',
  italic: '_',
  code: '`',
};

/**
 * Applies a toolbar command to `value` over the [start, end) selection and
 * returns the text plus the selection to restore. Insert-only: clicking Bold
 * twice nests markers rather than toggling them off, which is the cheap
 * behaviour the textarea's own undo already covers.
 */
export function applyMarkdownCommand(value: string, start: number, end: number, command: MarkdownCommand):
  { value: string; start: number; end: number } {
  const prefix = MARKDOWN_PREFIXES[command];
  if (prefix !== undefined) {
    const lineStart = value.lastIndexOf('\n', start - 1) + 1;
    const lineBreak = value.indexOf('\n', end);
    const lineEnd = lineBreak === -1 ? value.length : lineBreak;
    const block = value.slice(lineStart, lineEnd).split('\n')
      .map((line, index) => (command === 'number' ? `${index + 1}. ` : prefix) + line)
      .join('\n');
    return {
      value: value.slice(0, lineStart) + block + value.slice(lineEnd),
      start: lineStart,
      end: lineStart + block.length,
    };
  }
  const selected = value.slice(start, end);
  if (command === 'link') {
    const urlStart = start + selected.length + 3;
    return {
      value: `${value.slice(0, start)}[${selected}](url)${value.slice(end)}`,
      start: urlStart,
      end: urlStart + 3,
    };
  }
  // A fenced block is the only thing that renders a multi-line code selection.
  const fenced = command === 'code' && selected.includes('\n');
  const open = fenced ? '```\n' : MARKDOWN_WRAPS[command] ?? '';
  const close = fenced ? '\n```' : open;
  return {
    value: value.slice(0, start) + open + selected + close + value.slice(end),
    start: start + open.length,
    end: end + open.length,
  };
}

/**
 * Replaces the [start, end) selection with a ```suggestion block holding `lines`, with the caret
 * at the end of the last suggested line. The fence outgrows any backtick run inside the lines.
 */
export function insertSuggestion(value: string, start: number, end: number, lines: string[]):
  { value: string; start: number; end: number } {
  const before = value.slice(0, start);
  const after = value.slice(end);
  const longestRun = Math.max(0, ...(lines.join('\n').match(/`+/g) ?? []).map(run => run.length));
  const fence = '`'.repeat(Math.max(3, longestRun + 1));
  const opening = `${before && !before.endsWith('\n') ? '\n' : ''}${fence}suggestion\n${lines.join('\n')}`;
  const caret = before.length + opening.length;
  return {
    value: `${before}${opening}\n${fence}${after && !after.startsWith('\n') ? '\n' : ''}${after}`,
    start: caret,
    end: caret,
  };
}

function ToolbarIcon({ paths }: { paths: string[] }) {
  return (
    <svg viewBox="0 0 16 16" width="15" height="15" fill="none" stroke="currentColor"
      strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {paths.map((path, index) => <path d={path} key={index} />)}
    </svg>
  );
}

const MARKDOWN_ICONS: Record<MarkdownCommand, string[]> = {
  heading: ['M4 3v10', 'M12 3v10', 'M4 8h8'],
  bold: ['M5.5 3h3.2a2.4 2.4 0 0 1 0 4.8H5.5z', 'M5.5 7.8h3.8a2.6 2.6 0 0 1 0 5.2H5.5z'],
  italic: ['M6.5 3h4.5', 'M5 13h4.5', 'M9.5 3 7 13'],
  quote: ['M3.2 3.5v9', 'M6.5 5h6.3', 'M6.5 8h6.3', 'M6.5 11h4'],
  code: ['m5.8 4.8-3 3.2 3 3.2', 'm10.2 4.8 3 3.2-3 3.2'],
  link: [
    'M6.6 9.4 9.4 6.6',
    'M8.6 5.4 10 4a2.6 2.6 0 0 1 3.7 3.7L12.3 9.1',
    'M7.4 10.6 6 12a2.6 2.6 0 0 1-3.7-3.7L3.7 6.9',
  ],
  bullet: ['M3 4.4h.01', 'M3 8h.01', 'M3 11.6h.01', 'M6.2 4.4h7', 'M6.2 8h7', 'M6.2 11.6h7'],
  number: ['M2.3 3.7 3.4 3v3.4', 'M2.2 10.2h1.9L2.2 12.6h2', 'M6.2 4.4h7', 'M6.2 8h7', 'M6.2 11.6h7'],
  task: ['m2 4.3 1.2 1.3L5.6 3', 'm2 10.8 1.2 1.3L5.6 9.5', 'M8 4.4h5.4', 'M8 10.9h5.4'],
};

const MARKDOWN_GROUPS: Array<Array<{ command: MarkdownCommand; label: string }>> = [
  [
    { command: 'heading', label: 'Heading' },
    { command: 'bold', label: 'Bold' },
    { command: 'italic', label: 'Italic' },
  ],
  [
    { command: 'quote', label: 'Quote' },
    { command: 'code', label: 'Code' },
    { command: 'link', label: 'Link' },
  ],
  [
    { command: 'bullet', label: 'Bulleted list' },
    { command: 'number', label: 'Numbered list' },
    { command: 'task', label: 'Task list' },
  ],
];

function MarkdownToolbar({ onCommand, disabled = false }: { onCommand: (command: MarkdownCommand) => void; disabled?: boolean }) {
  return (
    <div className="pull-diff-review__toolbar" role="toolbar" aria-label="Formatting">
      {MARKDOWN_GROUPS.map((group, groupIndex) => (
        <Fragment key={groupIndex}>
          {groupIndex > 0 && <span className="pull-diff-review__divider" aria-hidden="true" />}
          {group.map(({ command, label }) => (
            <button type="button" key={command} title={label} aria-label={label}
              disabled={disabled}
              // The textarea keeps its selection because the button never takes focus.
              onMouseDown={event => event.preventDefault()}
              onClick={() => onCommand(command)}>
              <ToolbarIcon paths={MARKDOWN_ICONS[command]} />
            </button>
          ))}
        </Fragment>
      ))}
    </div>
  );
}

/** Applies toolbar edits at the textarea's caret and puts the selection back. */
export function markdownEdit(textareaRef: RefObject<HTMLTextAreaElement | null>, onChange: (value: string) => void,
  change: (value: string, start: number, end: number) => { value: string; start: number; end: number }): void {
  const textarea = textareaRef.current;
  if (textarea === null || textarea.disabled) return;
  const next = change(textarea.value, textarea.selectionStart, textarea.selectionEnd);
  onChange(next.value);
  requestAnimationFrame(() => {
    textarea.focus();
    textarea.setSelectionRange(next.start, next.end);
  });
}

/**
 * The thin composer for Markdown: the line for the words, then the host's buttons, the one that posts first, with formatting and preview at
 * the right end. Hosts own the textarea, so each keeps its own keys and mentions.
 */
export function MarkdownComposer({ className = '', value, repository, suggestion, preview, onPreviewChange, textareaRef, onChange, onSuggest, busy = false,
  isPrivate = false, destination, field, notice, children }: {
  className?: string;
  value: string;
  repository?: string;
  /** The base a suggestion previews against. */
  suggestion?: SuggestionBase;
  preview: boolean;
  onPreviewChange: (preview: boolean) => void;
  textareaRef: RefObject<HTMLTextAreaElement | null>;
  onChange: (value: string) => void;
  onSuggest?: () => void;
  busy?: boolean;
  isPrivate?: boolean;
  destination?: ReactNode;
  field: ReactNode;
  notice?: ReactNode;
  children: ReactNode;
}) {
  const [formatting, setFormatting] = useState(false);
  const keepCaret = (event: MouseEvent) => event.preventDefault();
  return <ThinComposer className={`pull-diff-review ${className}`.trim()} destination={destination} notice={notice}
    field={<>
      {formatting && !preview && <MarkdownToolbar disabled={busy}
        onCommand={command => markdownEdit(textareaRef, onChange, (text, start, end) => applyMarkdownCommand(text, start, end, command))} />}
      {preview && <div className="pull-diff-review__preview">
        {value.trim()
          ? <MarkdownBody body={value} repository={repository} suggestion={suggestion} />
          : <p className="pull-diff-review__nothing">Nothing to preview</p>}
      </div>}
      {field}
    </>}
    end={<>
      {isPrivate && <span className="pull-diff-review__private" title="Only you and the agent see this"><Lock size={12} aria-hidden="true" />Private</span>}
      {onSuggest !== undefined && !preview && <button type="button" className="agt-compose__chip is-icon" aria-label="Add a suggestion" title="Add a suggestion"
        disabled={busy} onMouseDown={keepCaret} onClick={onSuggest}><FileDiff size={16} aria-hidden="true" /></button>}
      {!preview && <button type="button" className="agt-compose__chip is-icon" aria-label="Formatting" title="Formatting" aria-expanded={formatting} disabled={busy}
        onMouseDown={keepCaret} onClick={() => setFormatting(now => !now)}><Type size={16} aria-hidden="true" /></button>}
      <button type="button" className="agt-compose__chip" aria-label="Preview" title="Preview" aria-pressed={preview} onClick={() => {
        onPreviewChange(!preview);
        if (preview) requestAnimationFrame(() => textareaRef.current?.focus());
      }}><Eye size={16} aria-hidden="true" /><span className="agt-compose__word">Preview</span></button>
    </>}>
    {children}
  </ThinComposer>;
}

/**
 * The Markdown composer behind line comments and review questions. Hosts own the header, the actions and when a keyboard submit or cancel
 * may run; a disabled action carries its reason as a title and as `statusMessage`.
 */
export default function MarkdownEditor({
  className,
  value,
  onChange,
  ariaLabel,
  placeholder,
  repository,
  suggestion,
  canSuggest = false,
  preview: controlledPreview,
  onPreviewChange,
  textareaRef,
  header,
  isPrivate = false,
  destination,
  statusMessage = null,
  error = null,
  busy = false,
  autoFocus = false,
  onSubmit,
  onCancel,
  children,
}: {
  className?: string;
  value: string;
  onChange: (value: string) => void;
  ariaLabel: string;
  placeholder?: string;
  repository?: string;
  /** The base a suggestion previews against. */
  suggestion?: SuggestionBase;
  /** Offers the suggestion button when the base lines are known. */
  canSuggest?: boolean;
  /** Controlled by a host that outlives this editor's DOM. */
  preview?: boolean;
  onPreviewChange?: (preview: boolean) => void;
  textareaRef?: RefObject<HTMLTextAreaElement | null>;
  header?: ReactNode;
  /** Every action here keeps the text between the user and the agent. */
  isPrivate?: boolean;
  /** Where the words post, when the page around the editor doesn't say. */
  destination?: ReactNode;
  /** Explains disabled actions; the live region stays mounted so a changed reason is announced. */
  statusMessage?: string | null;
  error?: string | null;
  busy?: boolean;
  autoFocus?: boolean;
  /** Cmd/Ctrl+Enter. */
  onSubmit?: () => void;
  /** Escape. */
  onCancel?: () => void;
  children: ReactNode;
}) {
  const [ownPreview, setOwnPreview] = useState(false);
  const preview = controlledPreview ?? ownPreview;
  const setPreview = (next: boolean) => {
    setOwnPreview(next);
    onPreviewChange?.(next);
  };
  const ownRef = useRef<HTMLTextAreaElement>(null);
  const bodyRef = textareaRef ?? ownRef;
  const suggestionLines = canSuggest ? suggestion?.lines ?? null : null;
  const statusId = useId();
  // A private note never reaches the provider, so nobody there could be mentioned.
  const mentions = useMentions({ repository: isPrivate ? undefined : repository, value, onChange, textareaRef: bodyRef });

  const composer = <MarkdownComposer className={header === undefined ? className : undefined} value={value} repository={repository} suggestion={suggestion} preview={preview}
    onPreviewChange={setPreview} textareaRef={bodyRef} onChange={onChange} busy={busy} isPrivate={isPrivate} destination={destination}
    onSuggest={suggestionLines === null ? undefined
      : () => markdownEdit(bodyRef, onChange, (text, start, end) => insertSuggestion(text, start, end, suggestionLines))}
    field={<>
      <textarea
        ref={bodyRef}
        className="agt-compose__input"
        value={value}
        rows={1}
        hidden={preview}
        disabled={busy}
        autoFocus={autoFocus}
        aria-label={ariaLabel}
        aria-describedby={statusId}
        placeholder={placeholder}
        {...(mentions.open ? mentions.inputProps : {})}
        onBlur={mentions.dismiss}
        onChange={event => {
          onChange(event.target.value);
          mentions.change(event.target);
        }}
        onKeyDown={event => {
          if (busy) return;
          // Ahead of the mention list, whose plain Enter would otherwise take Cmd+Enter as a pick.
          if ((event.metaKey || event.ctrlKey) && event.key === 'Enter' && onSubmit !== undefined) {
            event.preventDefault();
            onSubmit();
            return;
          }
          if (mentions.keyDown(event)) return;
          if (event.key === 'Escape' && onCancel !== undefined) {
            event.preventDefault();
            onCancel();
          }
        }} />
      {mentions.list}
    </>}
    notice={<>
      <p id={statusId} className={statusMessage ? 'pull-diff-review__status' : 'sr-only'} role="status">{statusMessage}</p>
      {error && <span className="pull-diff-review__error" role="alert">{error}</span>}
    </>}>
    {children}
  </MarkdownComposer>;
  return header === undefined ? composer : <div className={`markdown-framed ${className ?? ''}`.trim()}>{header}{composer}</div>;
}
