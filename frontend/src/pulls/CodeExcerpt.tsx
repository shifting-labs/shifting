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
import { Fragment, type ReactNode } from 'react';
import { withHiddenMarks } from '../hiddenMarks';

export type ReviewCommentLine = {
  lineNumber: number | null;
  prefix: ' ' | '+' | '-';
  text: string;
  /** Set for a comment in its diff: the number before the change, which a removed line shows, and whether the comment covers the line. */
  oldLine?: number | null;
  covered?: boolean;
  /** Said on a line of its own over this one, where lines before it are left out. */
  over?: string;
};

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
 * text block reads as code; long lines, usually minified, stay plain, as a file full of them would hold the window up. hljs escapes the source it highlights.
 */
export function SourceCode({ text: source, language }: { text: string; language: string | null }) {
  const text = withHiddenMarks(source);
  return language === null || text.length > 500
    ? <code>{text || ' '}</code>
    : <code className="hljs" dangerouslySetInnerHTML={{ __html: highlightedHtml(text || ' ', language) }} />;
}

/**
 * Commented lines drawn as Changes draws them: its gutter, marker, tint and keyword colors. A comment in its diff says aloud which lines it
 * covers; to the eye every line keeps its diff color.
 */
export default function CodeExcerpt({ path, lines, caption, renderLineNumber }: {
  path: string | null;
  lines: readonly ReviewCommentLine[];
  caption?: ReactNode;
  renderLineNumber?: (line: number) => ReactNode;
}) {
  const language = codeLanguage(path);
  const diff = lines.some(line => line.oldLine !== undefined);
  return (
    <div className="pull-diff-scroll">
      <table className={`pull-diff-code is-excerpt${diff ? ' is-comment' : ''}`}>
        <colgroup><col className="pull-diff-code__line-column" /><col /></colgroup>
        <tbody>
          {caption && <tr className="is-hunk"><td colSpan={2}>{caption}</td></tr>}
          {lines.map((line, index) => {
            const kind = line.prefix === '+' ? 'is-add' : line.prefix === '-' ? 'is-del' : 'is-context';
            return (
              <Fragment key={diff ? index : line.lineNumber ?? `index:${index}`}>
                {line.over !== undefined && <tr className="is-hunk"><td colSpan={2}>{line.over}</td></tr>}
                <tr className={`${kind}${line.covered === true ? ' is-covered' : ''}`}>
                  <td className="is-line">{line.lineNumber !== null && renderLineNumber ? renderLineNumber(line.lineNumber) : line.lineNumber ?? line.oldLine}</td>
                  <td className="is-source">
                    <span>{line.prefix === '+' ? '+' : line.prefix === '-' ? '−' : ' '}</span>
                    {diff && <span className="sr-only">{SPOKEN[line.prefix]}{line.covered === true ? ', in this comment' : ''}: </span>}
                    <SourceCode text={line.text} language={language} />
                  </td>
                </tr>
              </Fragment>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
