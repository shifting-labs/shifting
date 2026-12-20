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
import { Button, Textarea } from '@shifting/ui/slate';
import { FileCode2, LockKeyhole, MessageSquarePlus } from 'lucide-react';
import { useLayoutEffect, useRef, useState } from 'react';
import { forgetCached, getCached, setCached } from '../../dataCache';
import { errorMessage } from '../../errorMessage';
import type { ReviewDraftCodeLine } from '../agent-review/contracts';
import CodeExcerpt from '../CodeExcerpt';
import { inlineReviewComment, nextLineSelection, type LineSelection } from '../lineRangeSelection';
import { useHostingPresentation } from '../PullRequestWorkspace';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideLesson } from './contracts';
import './GuideEvidence.css';

type Source = GuideLesson['evidence'][number];
type Props = {
  source: Source;
  head: string;
  selectedLine?: number;
  draftKey: string;
  /** Without it the lines only read. */
  onAsk?: (source: string, line: number) => void;
  onGuideDraft?: PendingReviewCommentChange;
};

type Draft = { body: string; selection: LineSelection | null };

function sideFor(source: Source, head: string, lineCount: number): LineSelection['side'] | null {
  if (!source.path.trim() || source.path.includes('\0') || !/^(?:[a-f0-9]{40}|[a-f0-9]{64})$/.test(head)
    || !Number.isSafeInteger(source.startLine) || source.startLine < 1 || !Number.isSafeInteger(source.endLine)
    || lineCount !== source.endLine - source.startLine + 1 || source.excerpt.includes('\0')) return null;
  switch (source.kind) {
    case 'removed': return 'LEFT';
    case 'code':
    case 'doc':
    case 'test-source': return 'RIGHT';
    default: return null;
  }
}

export default function GuideEvidence(props: Props) {
  const { draftKey, head, source } = props;
  const key = `guide-review:${JSON.stringify([draftKey, head, source.id, source.path, source.kind, source.startLine, source.endLine])}`;
  return <EvidenceRange key={key} {...props} draftKey={key} />;
}

function EvidenceRange({ source, head, selectedLine, draftKey, onAsk, onGuideDraft }: Props) {
  const multiLine = useHostingPresentation().capabilities?.multiLineComments !== false;
  const [draft, setDraft] = useState<Draft>(() => getCached<Draft>(draftKey) ?? { body: '', selection: null });
  const [editing, setEditing] = useState(false);
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const box = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    // A resumed question or draft may be near the end of a long, wrapped excerpt.
    const area = box.current;
    const row = area?.querySelector<HTMLElement>('tr.is-covered');
    if (area && row && (row.offsetTop < area.scrollTop || row.offsetTop + row.offsetHeight > area.scrollTop + area.clientHeight)) {
      area.scrollTop = Math.max(0, row.offsetTop - 24);
    }
  }, [editing, selectedLine]);
  const excerpt = source.excerpt.split('\n');
  const side = sideFor(source, head, excerpt.length);
  const reviewing = editing && side !== null && onGuideDraft !== undefined;
  const selection = reviewing ? draft.selection : null;
  const { startLine, endLine } = source;
  // Head excerpts can include unchanged lines, so keep their prefix neutral.
  const code = excerpt.map<ReviewDraftCodeLine>((text, index) => ({ lineNumber: startLine + index, text, prefix: side === 'LEFT' ? '-' : ' ' }));
  const lines = code.map(line => ({
    ...line, covered: selection ? selection.start <= line.lineNumber && selection.end >= line.lineNumber : line.lineNumber === selectedLine,
  }));
  const change = (next: Draft) => {
    setFailure(null);
    setDraft(next);
    if (next.body) setCached(draftKey, next);
    else forgetCached(draftKey);
  };
  const select = (line: number, extend: boolean) => {
    if (!reviewing) return onAsk?.(source.id, line);
    change({ ...draft, selection: nextLineSelection(selection, side, line, multiLine && extend, line - startLine) });
  };
  const startDraft = () => {
    if (!side) return;
    if (!draft.body || !draft.selection) {
      const line = selectedLine !== undefined && Number.isSafeInteger(selectedLine) && selectedLine >= startLine && selectedLine <= endLine
        ? nextLineSelection(null, side, selectedLine, false, selectedLine - startLine) : null;
      change({ ...draft, selection: line });
    }
    setEditing(true);
    setSaved(false);
  };
  const comment = selection && selection.side === side && selection.start >= startLine && selection.end <= endLine
    && selection.start <= selection.end && (multiLine || selection.start === selection.end)
    ? inlineReviewComment(source.path, draft.body, selection, head) : null;
  const save = async () => {
    if (saving || !selection || !comment || !onGuideDraft) return;
    setSaving(true);
    setFailure(null);
    try {
      const codeLines = code.slice(selection.start - startLine, selection.end + 1 - startLine);
      await onGuideDraft({ kind: 'add', comment: { ...comment, codeLines } });
      // The drawer may have reopened with newer text while the local review was saving.
      if (getCached<Draft>(draftKey) === draft) forgetCached(draftKey);
      setDraft({ body: '', selection: null });
      setEditing(false);
      setSaved(true);
    }
    catch (error) {
      setFailure(errorMessage(error));
    }
    finally {
      setSaving(false);
    }
  };
  const file = source.kind === 'description' ? 'PR description' : source.path;
  const range = selection ? selection.start === selection.end ? `Line ${selection.start}` : `Lines ${selection.start}–${selection.end}` : null;
  return <section className="guide-evidence" aria-label={file}>
    <div className="guide-evidence__file">
      <FileCode2 size={14} aria-hidden="true" />
      <span title={file}>{file}</span>
    </div>
    <div className="guide-evidence__meta">
      <span>{side === 'LEFT' ? 'Removed · ' : ''}{startLine === endLine ? `Line ${startLine}` : `Lines ${startLine}–${endLine}`}</span>
      <span title={head}>PR head <code>{head.slice(0, 7)}</code></span>
    </div>
    <div ref={box} className="comment-excerpt guide-evidence__code">
      <CodeExcerpt path={side === null ? null : source.path} lines={lines} renderLineNumber={line =>
        <button type="button" disabled={saving || (!reviewing && !onAsk)} onClick={event => select(line, event.shiftKey)}
          aria-label={reviewing ? `Select line ${line}` : `Ask about line ${line}`}
          aria-pressed={reviewing ? selection !== null && line >= selection.start && line <= selection.end : undefined}>
          {line}
        </button>} />
    </div>
    {reviewing ? <>
      <div className="guide-evidence__private"><LockKeyhole size={13} aria-hidden="true" />Private draft{range && ` · ${range}`}</div>
      <span>Select a line number{multiLine ? ', then Shift-click to extend the range' : ''}.</span>
      <Textarea aria-label="Private review comment" placeholder="What should the author check?" disabled={saving}
        value={draft.body} onChange={event => change({ ...draft, body: event.target.value })} />
      <span>Review and edit in your pending review before posting.</span>
      {failure && <span role="alert">{failure}</span>}
      <div className="guide-evidence__actions">
        <Button type="button" variant="ghost" size="sm" disabled={saving} onClick={() => setEditing(false)}>Back</Button>
        <Button type="button" size="sm" disabled={!comment || saving} onClick={() => { void save(); }}>{saving ? 'Saving…' : 'Save private draft'}</Button>
      </div>
    </> : <>
      <div className="guide-evidence__actions">
        <span>{onAsk && 'Pick a line number to ask about it.'}</span>
        {side !== null && onGuideDraft && <Button type="button" variant="outline" size="xs" onClick={startDraft}>
          <MessageSquarePlus aria-hidden="true" />{draft.body ? 'Resume draft' : 'Draft comment'}
        </Button>}
      </div>
      {saved && <span role="status">Saved to your pending review.</span>}
    </>}
  </section>;
}
