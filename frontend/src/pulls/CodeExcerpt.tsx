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
import hljs from './highlight';
import { useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import type { CommentDiff } from './commentDiff';

export type ReviewCommentLine = {
  lineNumber: number | null;
  prefix: ' ' | '+' | '-';
  text: string;
  /** Set for a comment in its diff, which shows both numbers: the number before the change, and whether the comment covers the line. */
  oldLine?: number | null;
  covered?: boolean;
};

/** A comment's range past this many rows shows its first and last ones until the user opens the rest. */
const MAX_RANGE = 10;
const FIRST_SHOWN = 4;
const LAST_SHOWN = 2;
const PREFIXES = { add: '+', del: '-', context: ' ' } as const;
const SPOKEN = { '+': 'Added', '-': 'Removed', ' ': 'Unchanged' } as const;

/** highlight.js's own aliases name a grammar by file extension (java, ts, py, sh, yml…); anything else stays plain. */
export function codeLanguage(path: string | null): string | null {
  const name = path?.slice(path.lastIndexOf('/') + 1) ?? '';
  const extension = name.includes('.') ? name.slice(name.lastIndexOf('.') + 1).toLowerCase() : '';
  return extension !== '' && hljs.getLanguage(extension) !== undefined ? extension : null;
}

// Diff rows re-render on every hover and selection change, so each distinct line is highlighted once.
// ponytail: whole-cache clear at the cap; an LRU if very large diffs keep refilling it.
const highlighted = new Map<string, string>();

function highlightedHtml(text: string, language: string): string {
  const key = `${language}\n${text}`;
  let html = highlighted.get(key);
  if (html === undefined) {
    if (highlighted.size >= 20_000) highlighted.clear();
    html = hljs.highlight(text, { language, ignoreIllegals: true }).value;
    highlighted.set(key, html);
  }
  return html;
}

/**
 * One source line in its file's keyword colors. Lines are colored one at a time, so a line inside a block comment or
 * text block reads as code; very long lines, usually minified, stay plain. hljs escapes the source it highlights.
 */
export function SourceCode({ text, language }: { text: string; language: string | null }) {
  return language === null || text.length > 10_000
    ? <code>{text || ' '}</code>
    : <code className="hljs" dangerouslySetInnerHTML={{ __html: highlightedHtml(text || ' ', language) }} />;
}

/**
 * Commented lines drawn as Changes draws them: its gutter, marker, tint and keyword colors. A comment in its diff has both numbers, and
 * those of the lines it covers are marked, so what was added or removed still shows.
 */
export default function CodeExcerpt({ path, lines, caption, fold, renderLineNumber }: {
  path: string | null;
  lines: readonly ReviewCommentLine[];
  caption?: ReactNode;
  renderLineNumber?: (line: number) => ReactNode;
  /** Lines folded behind a button that says how many. */
  fold?: { from: number; to: number; onOpen: () => void };
}) {
  const language = codeLanguage(path);
  const diff = lines.some(line => line.oldLine !== undefined);
  const columns = diff ? 3 : 2;
  return (
    <table className={`pull-diff-code is-excerpt${diff ? ' is-comment' : ''}`}>
      <colgroup>{diff && <col className="pull-diff-code__line-column" />}<col className="pull-diff-code__line-column" /><col /></colgroup>
      <tbody>
        {caption && <tr className="is-hunk"><td colSpan={columns}>{caption}</td></tr>}
        {lines.map((line, index) => {
          if (fold !== undefined && index >= fold.from && index < fold.to) {
            return index === fold.from && (
              <tr key="fold" className="is-gap"><td colSpan={columns}><button type="button" onClick={fold.onOpen}>Show {fold.to - fold.from} more lines</button></td></tr>
            );
          }
          const kind = line.prefix === '+' ? 'is-add' : line.prefix === '-' ? 'is-del' : 'is-context';
          return (
            <tr key={diff ? index : line.lineNumber ?? `index:${index}`} className={`${kind}${line.covered === true ? ' is-covered' : ''}`}>
              {diff && <td className="is-line">{line.oldLine}</td>}
              <td className="is-line">{line.lineNumber !== null && renderLineNumber ? renderLineNumber(line.lineNumber) : line.lineNumber}</td>
              <td className="is-source">
                <span>{line.prefix === '+' ? '+' : line.prefix === '-' ? '−' : ' '}</span>
                {diff && <span className="sr-only">{SPOKEN[line.prefix]}{line.covered === true ? ', in this comment' : ''}: </span>}
                <SourceCode text={line.text} language={language} />
              </td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

/** What stays in view above the comment's first line: one line, however tall that line is once it wraps. */
const LINE_ABOVE = 18;

/** A comment in its diff. A long range folds its middle, and the box scrolls in place from the comment's first line. */
export function CommentExcerpt({ diff }: { diff: CommentDiff }) {
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  const { path, range, rows } = diff;
  // Once the user moves the code, its place is theirs. Until then its first line stays in view, also when the words beside it grow.
  const moved = useRef(false);
  const take = () => { moved.current = true; };
  useLayoutEffect(() => {
    const shown = box.current;
    const row = shown?.querySelector<HTMLElement>('tr.is-covered');
    moved.current = false;
    if (shown === null || row == null) return;
    const show = () => { if (!moved.current) shown.scrollTop = Math.max(0, row.offsetTop - LINE_ABOVE); };
    show();
    const sized = new ResizeObserver(show);
    sized.observe(shown);
    return () => sized.disconnect();
  }, [path, range]);
  if (rows.length === 0) return <p className="comment-excerpt is-missing">No diff available</p>;
  const first = rows.findIndex(row => row.covered);
  const end = rows.findLastIndex(row => row.covered) + 1;
  return (
    <div ref={box} className="comment-excerpt" role="group" aria-label={`Code: ${range}`} tabIndex={0} onWheel={take} onPointerDown={take} onKeyDown={take}>
      <CodeExcerpt path={path} lines={rows.map(row => ({ lineNumber: row.newLine, oldLine: row.oldLine, prefix: PREFIXES[row.kind], text: row.content, covered: row.covered }))}
        fold={!open && end - first > MAX_RANGE ? { from: first + FIRST_SHOWN, to: end - LAST_SHOWN, onOpen: () => setOpen(true) } : undefined} />
    </div>
  );
}
