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
import { AtSign, Bold, Code, Eye, FileDiff, Heading, Italic, Link, List, ListOrdered, ListTodo, Lock, TextQuote, Type, type LucideIcon } from 'lucide-react';
import Avatar from '../Avatar';
import { ThinComposer } from '../Composer';
import { focusTab } from '../tabNavigation';
import type { PullRequestViewer } from '../types';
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

type Tool = { command: MarkdownCommand | 'mention'; label: string; icon: LucideIcon };
const TOOLS: Tool[][] = [
  [
    { command: 'heading', label: 'Heading', icon: Heading },
    { command: 'bold', label: 'Bold', icon: Bold },
    { command: 'italic', label: 'Italic', icon: Italic },
    { command: 'quote', label: 'Quote', icon: TextQuote },
    { command: 'code', label: 'Code', icon: Code },
    { command: 'link', label: 'Link', icon: Link },
  ],
  [
    { command: 'number', label: 'Numbered list', icon: ListOrdered },
    { command: 'bullet', label: 'Bulleted list', icon: List },
    { command: 'task', label: 'Task list', icon: ListTodo },
  ],
];
const MENTION: Tool[] = [{ command: 'mention', label: 'Mention someone', icon: AtSign }];

function MarkdownToolbar({ textareaRef, onChange, onSuggest, mentions = false, disabled = false }: {
  textareaRef: RefObject<HTMLTextAreaElement | null>;
  onChange: (value: string) => void;
  onSuggest?: () => void;
  mentions?: boolean;
  disabled?: boolean;
}) {
  const apply = (command: Tool['command']) => {
    if (command !== 'mention') {
      markdownEdit(textareaRef, onChange, (text, start, end) => applyMarkdownCommand(text, start, end, command));
      return;
    }
    // Typed rather than set, so the host opens its list of people as it does for a key.
    const textarea = textareaRef.current;
    textarea?.focus();
    textarea?.ownerDocument.execCommand('insertText', false, /\S$/.test(textarea.value.slice(0, textarea.selectionStart)) ? ' @' : '@');
  };
  const button = (label: string, Icon: LucideIcon, onClick: () => void) => (
    // The textarea keeps its selection because the button never takes focus.
    <button type="button" key={label} title={label} aria-label={label} disabled={disabled} onMouseDown={event => event.preventDefault()} onClick={onClick}>
      <Icon size={16} aria-hidden="true" /></button>
  );
  return (
    <div className="pull-diff-review__toolbar" role="toolbar" aria-label="Formatting">
      {onSuggest !== undefined && button('Add a suggestion', FileDiff, onSuggest)}
      {[...TOOLS, ...(mentions ? [MENTION] : [])].map((group, index) => (
        <Fragment key={index}>
          {(index > 0 || onSuggest !== undefined) && <span className="pull-diff-review__divider" aria-hidden="true" />}
          {group.map(({ command, label, icon }) => button(label, icon, () => apply(command)))}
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

type MarkdownComposerProps = {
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
  destination?: ReactNode;
  field: ReactNode;
  notice?: ReactNode;
  /** The button that rewords the draft. */
  betterWords?: ReactNode;
  /** The actions, in the order they are drawn: what posts comes last in a comment box, and first in a private one. */
  children?: ReactNode;
};

/**
 * Where Markdown is written. Words that go to a pull request or issue are written in a comment box laid out as GitHub's own, and private words
 * to an agent in the thin composer, so the two are never mistaken. Hosts own the textarea, so each keeps its own keys and mentions.
 */
export function MarkdownComposer({ isPrivate = false, ...props }: MarkdownComposerProps & { isPrivate?: boolean }) {
  return isPrivate ? <PrivateComposer {...props} /> : <CommentBox {...props} />;
}

function Preview({ value, repository, suggestion }: Pick<MarkdownComposerProps, 'value' | 'repository' | 'suggestion'>) {
  return <div className="pull-diff-review__preview">
    {value.trim()
      ? <MarkdownBody body={value} repository={repository} suggestion={suggestion} />
      : <p className="pull-diff-review__nothing">Nothing to preview</p>}
  </div>;
}

function CommentBox({ className = '', value, repository, suggestion, preview, onPreviewChange, textareaRef, onChange, onSuggest, busy, destination, field, notice,
  betterWords, children }: MarkdownComposerProps) {
  const tab = (name: string, selected: boolean, onClick: () => void) => <button type="button" role="tab" aria-selected={selected} tabIndex={selected ? 0 : -1}
    onClick={onClick}>{name}</button>;
  return <div className={`pull-diff-review comment-box ${className}`.trim()}>
    {destination && <div className="agt-compose__to">{destination}</div>}
    <div className="comment-box__frame">
      <div className="comment-box__bar">
        <div className="comment-box__tabs" role="tablist" aria-label="Comment" onKeyDown={event => { if (focusTab(event)) onPreviewChange(!preview); }}>
          {tab('Write', !preview, () => {
            onPreviewChange(false);
            requestAnimationFrame(() => textareaRef.current?.focus());
          })}
          {tab('Preview', preview, () => onPreviewChange(true))}
        </div>
        {!preview && <MarkdownToolbar textareaRef={textareaRef} onChange={onChange} onSuggest={onSuggest} mentions disabled={busy} />}
      </div>
      <div className="comment-box__words">
        {preview && <Preview value={value} repository={repository} suggestion={suggestion} />}
        {field}
      </div>
      {betterWords && <div className="comment-box__foot">{betterWords}</div>}
    </div>
    {notice}
    {children && <div className="comment-box__actions">{children}</div>}
  </div>;
}

function PrivateComposer({ className = '', value, repository, suggestion, preview, onPreviewChange, textareaRef, onChange, onSuggest, busy = false, destination, field,
  notice, betterWords, children }: MarkdownComposerProps) {
  const [formatting, setFormatting] = useState(false);
  const keepCaret = (event: MouseEvent) => event.preventDefault();
  return <ThinComposer className={`pull-diff-review ${className}`.trim()} destination={destination} notice={notice}
    field={<>
      {formatting && !preview && <MarkdownToolbar textareaRef={textareaRef} onChange={onChange} disabled={busy} />}
      {preview && <Preview value={value} repository={repository} suggestion={suggestion} />}
      {field}
    </>}
    end={<>
      <span className="pull-diff-review__private" title="Only you and the agent see this"><Lock size={12} aria-hidden="true" />Private</span>
      {onSuggest !== undefined && !preview && <button type="button" className="agt-compose__chip is-icon" aria-label="Add a suggestion" title="Add a suggestion"
        disabled={busy} onMouseDown={keepCaret} onClick={onSuggest}><FileDiff size={16} aria-hidden="true" /></button>}
      {!preview && <button type="button" className="agt-compose__chip is-icon" aria-label="Formatting" title="Formatting" aria-expanded={formatting} disabled={busy}
        onMouseDown={keepCaret} onClick={() => setFormatting(now => !now)}><Type size={16} aria-hidden="true" /></button>}
      <button type="button" className="agt-compose__chip" aria-label="Preview" title="Preview" aria-pressed={preview} onClick={() => {
        onPreviewChange(!preview);
        if (preview) requestAnimationFrame(() => textareaRef.current?.focus());
      }}><Eye size={16} aria-hidden="true" /><span className="agt-compose__word">Preview</span></button>
    </>}>
    {children}{betterWords}
  </ThinComposer>;
}

/** Over a comment box: the user's own picture, and what the box is for. */
export function CommentHeading({ viewer, children }: { viewer: PullRequestViewer | null | undefined; children: ReactNode }) {
  return <header className="pull-diff-review__header">
    <Avatar login={viewer?.login ?? ''} avatarUrl={viewer?.avatarUrl} size={24} allowGitHubFallback={false} />
    <strong>{children}</strong>
  </header>;
}

/**
 * The editor behind line comments and review questions. Hosts own the header, the actions and when a keyboard submit or cancel may run; a
 * disabled action carries its reason as a title and as `statusMessage`.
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
  betterWords,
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
  betterWords?: ReactNode;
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
    onPreviewChange={setPreview} textareaRef={bodyRef} onChange={onChange} busy={busy} isPrivate={isPrivate} destination={destination} betterWords={betterWords}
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
