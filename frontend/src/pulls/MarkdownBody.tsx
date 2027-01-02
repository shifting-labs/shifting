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
import { useHostingPresentation } from './PullRequestWorkspace';
import { wordsPicture } from './wordsPictures';
import { shortSha } from '@shifting/ui/displayText';
import { coloredCode } from './highlight';
import { ArrowUpRight, CircleDot, GitPullRequest, Info, Lightbulb, MessageSquareWarning, OctagonAlert, TriangleAlert, type LucideIcon } from 'lucide-react';
import { createContext, Fragment, useCallback, useContext, useEffect, useId, useMemo, useState, type ChangeEvent, type MouseEvent, type ReactNode } from 'react';
import { Loading, Mention } from '@shifting/ui/slate';
import { FromChat } from '../chat/FromChat';
import { once } from '../dataCache';
import {
  openGitHubReference,
  openWebLink,
  parseGitHubReference,
  referenceHref,
  resolveGitHubReference,
  type GitHubReference,
  type GitHubReferencePreview,
} from '../githubReference';
import ReferenceCard, { previewMarkdown, stateChip, useHoverCard, type HoverCard, type ReferenceCardItem } from '../ReferenceCard';
import type { GitHubCodeSnippetDto } from '../types';
import MermaidDiagram from './MermaidDiagram';

type GitHubCodePermalink = {
  href: string;
  owner: string;
  repo: string;
  commit: string;
  path: string;
  startLine: number;
  endLine: number;
};

type Block =
  | { kind: 'heading'; level: number; text: string }
  | { kind: 'paragraph'; text: string }
  | { kind: 'task'; checked: boolean; text: string }
  | { kind: 'code'; language: string; text: string }
  | { kind: 'list'; ordered: boolean; start?: number; items: string[] }
  | { kind: 'table'; headers: string[]; rows: string[][]; aligns: Array<'left' | 'center' | 'right'> }
  | { kind: 'quote'; text: string }
  | { kind: 'alert'; label: string; text: string }
  | { kind: 'details'; summary: string; text: string }
  | { kind: 'code-reference'; reference: GitHubCodePermalink }
  | { kind: 'rule' };

type Fence = { marker: '`' | '~'; length: number; language: string };

/** The head-side lines a review comment covers; `lines` is null when their text could not be resolved. */
export type SuggestionBase = { startLine: number; lines: string[] | null };

const TASK_LINE = /^(\s*(?:[-*+]\s+)?)(?:\(([ xX*✓])\)|\[([ xX])\])\s+(.+)$/;
const SOURCE_TASK_LINE = /^(\s*(?:[-*+]\s+)?)(?:\(([ xX*✓]|&#(?:x0*2713|0*10003);)\)|\[([ xX])\])(\s+.+)$/i;
// ponytail: Covers bot-generated HTTP definitions; use a GFM parser for the full reference grammar.
const HTTP_LINK_REFERENCE_DEFINITION = /^ {0,3}\[(?![ \t]*\])([^\]\r\n]+)\]:[ \t]*(https?:\/\/[^\s<>()]+)[ \t]*$/i;

function openingFence(line: string): Fence | null {
  const match = line.match(/^ {0,3}(`{3,}|~{3,})(.*)$/);
  if (!match || (match[1][0] === '`' && match[2].includes('`'))) return null;
  return {
    marker: match[1][0] as Fence['marker'],
    length: match[1].length,
    language: match[2].trim().split(/\s+/, 1)[0] ?? '',
  };
}

function closesFence(line: string, fence: Fence) {
  const match = line.match(/^ {0,3}(`{3,}|~{3,})\s*$/);
  return match?.[1][0] === fence.marker && match[1].length >= fence.length;
}

const CODE_INDENT = /^(?: {4}| {0,3}\t)/;
const ALERT_ICONS: Record<string, LucideIcon> = {
  note: Info, tip: Lightbulb, important: MessageSquareWarning, warning: TriangleAlert, caution: OctagonAlert,
};

/** Flags the lines GitHub renders as indented code: 4+ columns in after a blank line, outside fences and list items. */
function indentedCodeLines(lines: string[]) {
  const code = lines.map(() => false);
  let fence: Fence | null = null;
  let blank = true;
  let listItem = false;
  let lastCode = -1;
  for (let index = 0; index < lines.length; index++) {
    const line = lines[index];
    if (fence) {
      if (closesFence(line, fence)) fence = null;
    }
    else if (!line.trim()) {
      blank = true;
      continue;
    }
    else if (CODE_INDENT.test(line) && (lastCode >= 0 || (blank && !listItem))) {
      code.fill(true, lastCode >= 0 ? lastCode + 1 : index, index + 1);
      lastCode = index;
    }
    else {
      lastCode = -1;
      fence = openingFence(line);
      if (/^\s*(?:[-*+]|\d{1,9}[.)])(?:\s|$)/.test(line)) listItem = true;
      else if (blank && !/^\s/.test(line)) listItem = false;
    }
    blank = false;
  }
  return code;
}

/** Rewrites indented code as fenced code, which the rest of the pipeline already keeps verbatim. */
function fenceIndentedCode(markdown: string) {
  const lines = markdown.split(/\r\n|\r|\n/);
  const code = indentedCodeLines(lines);
  const output: string[] = [];
  for (let start = 0; start < lines.length; start++) {
    if (!code[start]) {
      output.push(lines[start]);
      continue;
    }
    let end = start;
    while (code[end + 1]) end++;
    const content = lines.slice(start, end + 1).map(line => line.replace(/^(?: {0,3}\t| {1,4})/, ''));
    const fence = '`'.repeat(Math.max(3, ...content.map(line => (line.match(/^ {0,3}(`+)/)?.[1].length ?? 0) + 1)));
    output.push(fence, ...content, fence);
    start = end;
  }
  return output.join('\n');
}

function withoutHtmlComments(line: string, insideComment: boolean) {
  let visible = '';
  let cursor = 0;
  while (cursor < line.length) {
    if (insideComment) {
      const end = line.indexOf('-->', cursor);
      if (end < 0) return { visible: visible + ' '.repeat(line.length - cursor), insideComment: true };
      visible += ' '.repeat(end + 3 - cursor);
      cursor = end + 3;
      insideComment = false;
      continue;
    }
    const start = line.indexOf('<!--', cursor);
    if (start < 0) return { visible: visible + line.slice(cursor), insideComment: false };
    visible += line.slice(cursor, start) + ' '.repeat(4);
    cursor = start + 4;
    insideComment = true;
  }
  return { visible, insideComment };
}

function normalizeLinkLabel(label: string) {
  return label.trim().replace(/\s+/g, ' ').toLowerCase();
}

function extractHttpLinkDefinitions(markdown: string) {
  const sourceParts = markdown.split(/(\r\n|\r|\n)/);
  const definitions = new Map<string, string>();
  let fence: Fence | null = null;
  let insideComment = false;
  let paragraph = false;

  for (let index = 0; index < sourceParts.length; index += 2) {
    const line = sourceParts[index];
    if (fence) {
      if (closesFence(line, fence)) fence = null;
      continue;
    }
    if (!insideComment) {
      const opening = openingFence(line);
      if (opening) {
        fence = opening;
        paragraph = false;
        continue;
      }
    }
    const masked = withoutHtmlComments(line, insideComment);
    insideComment = masked.insideComment;
    if (!masked.visible.trim()) {
      paragraph = false;
      continue;
    }
    const definition = paragraph ? null : masked.visible.match(HTTP_LINK_REFERENCE_DEFINITION);
    if (!definition) {
      paragraph = true;
      continue;
    }
    const label = normalizeLinkLabel(definition[1]);
    if (!definitions.has(label)) definitions.set(label, definition[2]);
    sourceParts[index] = '';
  }
  return { body: sourceParts.join(''), definitions };
}

/** Toggles one rendered task by ordinal without rewriting unrelated Markdown. */
export function toggleMarkdownTask(markdown: string, taskIndex: number, checked: boolean) {
  if (!Number.isSafeInteger(taskIndex) || taskIndex < 0) return markdown;
  const sourceParts = markdown.split(/(\r\n|\r|\n)/);
  const indentedCode = indentedCodeLines(sourceParts.filter((_part, index) => index % 2 === 0));
  let fence: Fence | null = null;
  let insideComment = false;
  let quote = false;
  let alert = false;
  let currentTask = 0;

  for (let index = 0; index < sourceParts.length; index += 2) {
    const sourceLine = sourceParts[index];
    if (indentedCode[index / 2]) continue;
    if (fence) {
      if (closesFence(sourceLine, fence)) fence = null;
      continue;
    }
    if (!insideComment) {
      const opening = openingFence(sourceLine);
      if (opening) {
        fence = opening;
        continue;
      }
    }
    const masked = withoutHtmlComments(sourceLine, insideComment);
    const visibleLine = masked.visible;
    insideComment = masked.insideComment;
    if (alert) {
      if (visibleLine.startsWith('>')) continue;
      alert = false;
    }
    if (quote) {
      if (visibleLine.trim()) continue;
      quote = false;
      continue;
    }
    if (/^> \[!(?:NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*$/i.test(visibleLine)) {
      alert = true;
      continue;
    }
    if (visibleLine.startsWith('>')) {
      quote = true;
      continue;
    }
    const task = visibleLine.match(SOURCE_TASK_LINE);
    if (!task) continue;
    if (currentTask++ !== taskIndex) continue;

    const parenthesized = task[2] !== undefined;
    const wasChecked = (task[2] ?? task[3]).trim() !== '';
    if (wasChecked === checked) return markdown;
    const marker = parenthesized ? `(${checked ? '*' : ' '})` : `[${checked ? 'x' : ' '}]`;
    const markerStart = task[1].length;
    const markerLength = parenthesized ? task[2].length + 2 : 3;
    sourceParts[index] = sourceParts[index].slice(0, markerStart)
      + marker
      + sourceParts[index].slice(markerStart + markerLength);
    return sourceParts.join('');
  }
  return markdown;
}

/** The offset just past the `</details>` closing the tag at `start`, or the end of the text when it never closes. */
function detailsEnd(text: string, start: number) {
  const tag = /<\/?details(?:\s[^>]*)?>/gi;
  tag.lastIndex = start;
  let depth = 0;
  for (let match = tag.exec(text); match; match = tag.exec(text)) {
    depth += match[0].startsWith('</') ? -1 : 1;
    if (depth === 0) return tag.lastIndex;
  }
  return text.length;
}

// What follows "<" in an HTML tag as CommonMark reads one: a name, then attributes. Any other text between angle brackets, such as
// "<, <=, >" or "a < b and c > d", is prose and stays.
const TAG = /(?:\/[a-z][a-z0-9-]*\s*|[a-z][a-z0-9-]*(?:\s+[a-z_:][\w.:-]*(?:\s*=\s*(?:[^\s"'=<>`]+|'[^']*'|"[^"]*"))?)*\s*\/?|![a-z][^>]*)>/.source;
const ANY_TAG = new RegExp(`<${TAG}`, 'gi');
const UNRENDERED_TAG = new RegExp(`<(?!\\/?(?:details|summary|strong|sub)[\\s>])${TAG}`, 'gi');

function stripHtml(value: string) {
  return decodeEntities(value.replace(ANY_TAG, '')).trim();
}

function htmlToMarkdown(value: string) {
  const lines = value.split('\n');
  const parts: string[] = [];
  let prose: string[] = [];
  let insideComment = false;
  for (let index = 0; index < lines.length; index++) {
    const fence = insideComment ? null : openingFence(lines[index]);
    if (!fence) {
      insideComment = withoutHtmlComments(lines[index], insideComment).insideComment;
      prose.push(lines[index]);
      continue;
    }
    parts.push(htmlProseToMarkdown(prose.join('\n')));
    prose = [];
    const start = index++;
    while (index < lines.length && !closesFence(lines[index], fence)) index++;
    parts.push(lines.slice(start, index + 1).join('\n'));
  }
  parts.push(htmlProseToMarkdown(prose.join('\n')));
  return parts.join('\n');
}

// Code and bracketed link destinations are not HTML; an unclosed code span must not protect later paragraphs.
function htmlProseToMarkdown(value: string) {
  let quotePrefix = '';
  return decodeEntities(value
    .replace(/\\[!-/:-@[-`{-~]|(?<!`)(`+)(?!`)(?:(?!\n[ \t]*\n)[^])*?(?<!`)\1(?!`)|(?<=\]\()<[^<>\r\n]+>(?=\))|&(?:lt|gt|#(?:x0*3[ce]|0*(?:60|62)));/gi,
      part => part.startsWith('&') ? `\\${part}` : part.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;'))
    .replace(/<!--[^]*?-->/g, '')
    .replace(/<(https?:\/\/[^>\s]+)>/gi, '$1')
    .replace(/<img\s[^>]*>/gi, tag => {
      const source = tag.match(/\ssrc=["']([^"']+)["']/i)?.[1];
      return source ? `![${tag.match(/\salt=["']([^"']*)["']/i)?.[1] ?? ''}](${source})` : '';
    })
    .replace(/<a\s([^<>]*)>((?:(?!<a\s)[^])*?)<\/a>/gi, (link, attributes: string, label: string) => {
      const href = attributes.match(/(?:^|\s)href=["']([^"']+)["']/i)?.[1];
      return href === undefined ? link : `[${stripHtml(label)}](${href})`;
    })
    // Block parsing needs quote markers on the new lines too, including inside alerts.
    .replace(/(?:^|\n)(?:>[ \t]?)+|\n|<br\s*(?:\/\s*)?>|<\/(?:p|div|li|tr|table)>/gi, part => {
      if (part.startsWith('<')) return `\n${quotePrefix}`;
      quotePrefix = part.trimStart();
      return part;
    })
    .replace(/<(\/?)(strong|sub)(?:\s[^>]*)?>/gi, (_tag, closing: string, name: string) => `<${closing}${name.toLowerCase()}>`)
    .replace(UNRENDERED_TAG, ''));
}

function decodeEntities(value: string) {
  return value
    .replace(/&#(x[0-9a-f]+|\d+);/gi, (entity, encoded: string) => {
      const codePoint = Number(encoded[0].toLowerCase() === 'x' ? `0${encoded}` : encoded);
      return codePoint <= 0x10ffff ? String.fromCodePoint(codePoint) : entity;
    })
    .replaceAll('&lt;', '<')
    .replaceAll('&gt;', '>')
    .replaceAll('&quot;', '"')
    .replaceAll('&#39;', "'")
    .replaceAll('&amp;', '&');
}

export function tableCells(line: string) {
  const trimmed = line.trim();
  if (!trimmed.includes('|')) return null;
  // GFM escapes a pipe after any backslash, regardless of backslash parity.
  const result = trimmed.split(/(?<!\\)\|/);
  if (trimmed.startsWith('|')) result.shift();
  if (result.at(-1) === '') result.pop();
  return result.map(cell => cell.trim().replace(/\\\|/g, '|'));
}

export function tableAlignments(line: string) {
  const cells = tableCells(line);
  if (!cells?.length || cells.some(cell => !/^:?-+:?$/.test(cell))) return null;
  return cells.map((cell): 'left' | 'center' | 'right' => {
    if (cell.startsWith(':') && cell.endsWith(':')) return 'center';
    return cell.endsWith(':') ? 'right' : 'left';
  });
}

// Each character can be read in one way only, since a second way for every link doubles the time. What stands in brackets holds no other "["
// and an address no "](", so a text of thousands of them isn't read to its end from each one.
const LINK_DESTINATION = /<[^<>\r\n]+>|[^)<\]][^)\]]*(?:\](?!\()[^)\]]*)*/.source;
const IMAGE_ALT = /[^[\]]*/.source;
const IMAGE_TOKEN = String.raw`!\[${IMAGE_ALT}\]\((?:${LINK_DESTINATION})\)`;
const LINK_LABEL = String.raw`(?:${IMAGE_TOKEN}|\\.|[^[\]\\])+`;
const IMAGE = new RegExp(String.raw`^!\[(${IMAGE_ALT})\]\((${LINK_DESTINATION})\)$`);
const DIRECT_LINK = new RegExp(String.raw`^\[(${LINK_LABEL})\]\((${LINK_DESTINATION})\)$`);

const INLINE_TOKEN = new RegExp([
  /\\[!-/:-@[-`{-~]/.source,
  IMAGE_TOKEN,
  /\*\*(?:\\.|[^*\\]|\*(?!\*))+?\*\*|(?<!\w)__[^_]+__(?!\w)|\*[^*\s][^*]*\*/.source,
  // Underscore emphasis can only contain underscores that are inside a word.
  /(?<=^|[\s\p{P}\p{S}])_(?!\s)(?:\\.|[^_\\]|(?<=[^\s\p{P}\p{S}])_(?=[^\s\p{P}\p{S}]))+?(?<!\s)_(?=$|[\s\p{P}\p{S}])/u.source,
  /(?<!`)(?<ticks>`+)(?!`)(?:(?!\n[ \t]*\n)[^])*?(?<!`)\k<ticks>(?!`)/.source,
  String.raw`\[${LINK_LABEL}\]\((?:${LINK_DESTINATION})\)`,
  /\[[^[\]]+\]\[[^[\]]*\]|\[[^[\]]+\]/.source,
  /https?:\/\/[^\s<>()\]]*[^\s<>()\].,!?;:'"]|@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?/.source,
  /<(?<tag>strong|sub)>[^]*?<\/\k<tag>>/.source,
].join('|'), 'gu');

/** In a chat no repository is the text's own: a link names its repository, and a bare `#12` names nothing. */
const ANY_REPOSITORY = '*';

export function parseGitHubCodePermalink(value: string, repository?: string): GitHubCodePermalink | null {
  if (!repository) return null;
  let url: URL;
  try {
    url = new URL(value);
  }
  catch {
    return null;
  }
  if (url.protocol !== 'https:' || url.hostname.toLowerCase() !== 'github.com'
      || url.port || url.username || url.password
      || (url.search !== '' && url.search !== '?plain=1')) return null;
  const file = url.pathname.match(/^\/([^/]+)\/([^/]+)\/blob\/([0-9a-f]{40})\/(.+)$/i);
  const range = url.hash.match(/^#L(\d+)(?:-L(\d+))?$/i);
  if (!file || !range) return null;
  let owner: string;
  let repo: string;
  let path: string;
  try {
    owner = decodeURIComponent(file[1]);
    repo = decodeURIComponent(file[2]);
    path = decodeURIComponent(file[4]);
  }
  catch {
    return null;
  }
  if (repository !== ANY_REPOSITORY && `${owner}/${repo}`.toLowerCase() !== repository.toLowerCase() || !path) return null;
  const startLine = Number(range[1]);
  const endLine = Number(range[2] ?? range[1]);
  if (!Number.isSafeInteger(startLine) || !Number.isSafeInteger(endLine)
      || startLine <= 0 || endLine < startLine || endLine - startLine >= 20) return null;
  return { href: value, owner, repo, commit: file[3], path, startLine, endLine };
}

export function markdownBlocks(markdown: string, repository?: string): Block[] {
  const blocks: Block[] = [];
  const lines = markdown.replaceAll('\r\n', '\n').split('\n');
  let paragraph: string[] = [];
  let list: { ordered: boolean; start?: number; items: string[] } | null = null;
  let code: { fence: Fence; lines: string[] } | null = null;

  const flushParagraph = () => {
    if (paragraph.length === 0) return;
    const text = paragraph.join('\n');
    let cursor = 0;
    for (const match of text.matchAll(INLINE_TOKEN)) {
      const start = match.index ?? 0;
      const end = start + match[0].length;
      const before = text[start - 1];
      const after = text[end];
      if ((before && !/\s/.test(before)) || (after && !/\s/.test(after))) continue;
      const reference = parseGitHubCodePermalink(match[0], repository);
      if (!reference) continue;
      const leading = text.slice(cursor, start).trim();
      if (leading) blocks.push({ kind: 'paragraph', text: leading });
      blocks.push({ kind: 'code-reference', reference });
      cursor = end;
    }
    const trailing = text.slice(cursor).trim();
    if (trailing) blocks.push({ kind: 'paragraph', text: trailing });
    paragraph = [];
  };
  const flushList = () => {
    if (list) blocks.push({ kind: 'list', ...list });
    list = null;
  };
  const flush = () => {
    flushParagraph();
    flushList();
  };

  for (let index = 0; index < lines.length; index++) {
    const line = lines[index];
    if (code) {
      if (closesFence(line, code.fence)) {
        blocks.push({ kind: 'code', language: code.fence.language, text: code.lines.join('\n') });
        code = null;
      }
      else code.lines.push(line);
      continue;
    }
    const fence = openingFence(line);
    if (fence) {
      flush();
      code = { fence, lines: [] };
      continue;
    }
    if (!line.trim()) {
      flush();
      continue;
    }
    const disclosure = line.replace(/\\[!-/:-@[-`{-~]|(?<!`)(`+)(?!`)[^]*?(?<!`)\1(?!`)/g,
      part => part.startsWith('`') ? ' '.repeat(part.length) : part).match(/(?<!\\)<details(?:\s[^>]*)?>/i);
    if (disclosure) {
      const lead = line.slice(0, disclosure.index).trim();
      if (lead) paragraph.push(lead);
      flush();
      const rest = lines.slice(index).join('\n');
      const open = (disclosure.index ?? 0) + disclosure[0].length;
      const end = detailsEnd(rest, disclosure.index ?? 0);
      const inner = rest.slice(open, end).replace(/<\/details>$/i, '');
      const summary = inner.match(/^\s*<summary(?:\s[^>]*)?>([\s\S]*?)<\/summary>/i);
      blocks.push({ kind: 'details', summary: summary?.[1].trim() ?? '', text: summary ? inner.slice(summary[0].length) : inner });
      index += rest.slice(0, end).split('\n').length - 1;
      const tail = rest.slice(end).split('\n', 1)[0];
      // Re-read what followed the closing tag on its own line instead of dropping it.
      if (tail.trim()) {
        lines[index] = tail;
        index--;
      }
      continue;
    }
    const codeReference = parseGitHubCodePermalink(line.trim(), repository);
    if (codeReference) {
      flush();
      blocks.push({ kind: 'code-reference', reference: codeReference });
      continue;
    }
    const headers = tableCells(line);
    const aligns = index + 1 < lines.length ? tableAlignments(lines[index + 1]) : null;
    if (headers && aligns && headers.length === aligns.length) {
      flush();
      const rows: string[][] = [];
      let cursor = index + 2;
      for (; cursor < lines.length; cursor++) {
        const cells = tableCells(lines[cursor]);
        if (!cells) break;
        rows.push(cells.slice(0, headers.length));
      }
      blocks.push({ kind: 'table', headers, rows, aligns });
      index = cursor - 1;
      continue;
    }
    const heading = line.match(/^(#{1,6})\s+(.+)$/);
    if (heading) {
      flush();
      blocks.push({ kind: 'heading', level: heading[1].length, text: heading[2] });
      continue;
    }
    if (/^\s*([-*_])(?:\s*\1){2,}\s*$/.test(line)) {
      flush();
      blocks.push({ kind: 'rule' });
      continue;
    }
    const task = line.match(TASK_LINE);
    if (task) {
      flush();
      blocks.push({ kind: 'task', checked: (task[2] ?? task[3]) !== ' ', text: task[4] });
      continue;
    }
    const item = line.match(/^\s*(?:(\d+)[.)]|[-*+])\s+(.+)$/);
    if (item) {
      flushParagraph();
      const ordered = item[1] !== undefined;
      if (list && list.ordered !== ordered) flushList();
      if (!list) list = { ordered, ...(ordered && Number(item[1]) !== 1 ? { start: Number(item[1]) } : {}), items: [] };
      list.items.push(item[2]);
      continue;
    }
    const alert = line.match(/^> \[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*$/i);
    if (alert) {
      flush();
      const content: string[] = [];
      while (index + 1 < lines.length && lines[index + 1].startsWith('>')) {
        content.push(lines[++index].replace(/^>\s?/, ''));
      }
      blocks.push({ kind: 'alert', label: alert[1], text: content.join('\n') });
      continue;
    }
    const quote = line.match(/^>\s?(.*)$/);
    if (quote) {
      flush();
      const content = [quote[1]];
      while (index + 1 < lines.length) {
        const next = lines[index + 1];
        const continuedQuote = next.match(/^>\s?(.*)$/);
        if (continuedQuote) {
          content.push(continuedQuote[1]);
          index++;
        }
        else if (next.trim()) content.push(lines[++index]);
        else break;
      }
      blocks.push({ kind: 'quote', text: content.join('\n') });
      continue;
    }
    // Like GitHub, a line that starts no block of its own continues the list item or task above it.
    const previous = blocks.at(-1);
    if (list) list.items[list.items.length - 1] += `\n${line.trim()}`;
    else if (previous?.kind === 'task' && paragraph.length === 0 && lines[index - 1].trim()) previous.text += `\n${line.trim()}`;
    else paragraph.push(line.trim());
  }
  if (code) blocks.push({ kind: 'code', language: code.fence.language, text: code.lines.join('\n') });
  flush();
  return blocks;
}

function linkDestination(value: string) {
  return value.startsWith('<') && value.endsWith('>') ? value.slice(1, -1) : value;
}

// ponytail: with neither https:// nor a path only these endings count, since `README.md` and `main.rs` name files; add an ending once it's used to mislead.
const ADDRESS = /https?:\/\/\S*|^(?:[\p{L}\p{N}-]+\.)+(?:\p{L}{2,}\/|(?:com|org|net|edu|gov|io|dev|app|ai|co|eu|uk|de|fr|nl|jp|cn)(?=[:?#]|[^\p{L}\p{N}]*$))/iu;

function hostOf(address: string): string | null {
  try { return new URL(/^https?:/i.test(address) ? address : `https://${address}`).hostname.replace(/^www\./, ''); }
  catch { return null; }
}

/** The words of a link, or where it goes when they are the address of another site: whoever wrote it chose both. */
function linkWords(text: string, href: string): string {
  // As it reads once drawn: a picture as its description, and without marks and characters that don't show.
  const address = text.normalize('NFKC').replace(/!\[([^[\]]*)\]\([^)]*\)/g, '$1').replace(/<\/?(?:strong|sub)>|[\\*_`\p{Default_Ignorable_Code_Point}]/gu, '').replace(/^[^\p{L}\p{N}]+/u, '').match(ADDRESS)?.[0];
  const host = address === undefined ? undefined : hostOf(address);
  return host === undefined || host !== null && host === hostOf(href) ? text : href;
}

type WebLinkResolver = (href: string) => string | null;

function openMarkdownLink(href: string, resolveWebLink?: WebLinkResolver) {
  return resolveWebLink === undefined ? openWebLink(href) : window.bridge.openInAppBrowser(href);
}

// The native issue and pull request views cannot scroll to a comment. Keep the full URL for the browser.
function gitHubCommentLabel(href: string, repository?: string): string | null {
  if (!/#(?:issuecomment-|pullrequestreview-|(?:discussion_)?r)[1-9]\d*$/.test(href)) return null;
  const reference = parseGitHubReference(href.replace(/(\/pull\/\d+)\/(?:files|changes)\/?(?=[?#])/, '$1'));
  if (!reference) return null;
  const repo = `${reference.owner}/${reference.repo}`;
  return `${repo.toLowerCase() === repository?.toLowerCase() ? '' : repo}#${reference.number} (comment)`;
}

const EMPTY_LINK_DEFINITIONS = new Map<string, string>();

export function inline(
  text: string,
  keyPrefix: string,
  definitions: ReadonlyMap<string, string> = EMPTY_LINK_DEFINITIONS,
  repository?: string,
  agent = false,
  resolveWebLink?: WebLinkResolver,
): ReactNode[] {
  const parts: string[] = [];
  let cursor = 0;
  for (const match of text.matchAll(INLINE_TOKEN)) {
    parts.push(text.slice(cursor, match.index), match[0]);
    cursor = match.index + match[0].length;
  }
  parts.push(text.slice(cursor));
  return parts.filter(Boolean).map((part, index, all) => {
    const key = `${keyPrefix}-${index}`;
    if (/^\\[!-/:-@[-`{-~]$/.test(part)) return <Fragment key={key}>{part.slice(1)}</Fragment>;
    const html = part.match(/^<(strong|sub)>([^]*)<\/\1>$/);
    if (html) {
      const Tag = html[1] as 'strong' | 'sub';
      return <Tag key={key}>{inline(html[2], `${key}-html`, definitions, repository, agent, resolveWebLink)}</Tag>;
    }
    const directLink = part.match(DIRECT_LINK);
    const linkedImage = directLink?.[1].match(IMAGE);
    if (directLink && linkedImage) {
      const href = resolveWebLink === undefined ? linkDestination(directLink[2]) : resolveWebLink(linkDestination(directLink[2]));
      const src = resolveWebLink === undefined ? linkDestination(linkedImage[2]) : resolveWebLink(linkDestination(linkedImage[2]));
      if (!href || !src) return <span key={key}>{linkedImage[1]} ({linkDestination(linkedImage[2])})</span>;
      return <a className="md-image-link" key={key} href={href} onClick={event => {
        event.preventDefault(); void openMarkdownLink(href, resolveWebLink);
      }}><Picture src={src} alt={linkedImage[1]} to={href} /></a>;
    }
    const image = part.match(IMAGE);
    if (image) {
      const src = resolveWebLink === undefined ? linkDestination(image[2]) : resolveWebLink(linkDestination(image[2]));
      return src || wordsPicture(linkDestination(image[2]), false) !== undefined ? <Picture key={key} src={src ?? ''} raw={linkDestination(image[2])} alt={image[1]} /> : <span key={key}>{image[1]} ({linkDestination(image[2])})</span>;
    }
    if ((part.startsWith('**') && part.endsWith('**')) || (part.startsWith('__') && part.endsWith('__'))) return <strong key={key}>{inline(part.slice(2, -2), `${key}-strong`, definitions, repository, agent, resolveWebLink)}</strong>;
    if ((part.startsWith('_') && part.endsWith('_')) || (part.startsWith('*') && part.endsWith('*'))) return <em key={key}>{inline(part.slice(1, -1), `${key}-em`, definitions, repository, agent, resolveWebLink)}</em>;
    const codeFence = part.match(/^`+/)?.[0];
    if (codeFence && part.endsWith(codeFence)) {
      const code = part.slice(codeFence.length, -codeFence.length).replaceAll('\n', ' ');
      return <code key={key}>{code.startsWith(' ') && code.endsWith(' ') && code.trim() ? code.slice(1, -1) : code}</code>;
    }
    const referenceLink = directLink ? null : part.match(/^\[([^\]]+)\](?:\[([^\]]*)\])?$/);
    const definitionLabel = referenceLink ? referenceLink[2] || referenceLink[1] : null;
    const definition = definitionLabel ? definitions.get(normalizeLinkLabel(definitionLabel)) : undefined;
    const bareUrl = /^https?:\/\//i.test(part) ? part : undefined;
    const linkText = bareUrl ?? directLink?.[1] ?? (definition ? referenceLink?.[1] : undefined);
    const destination = bareUrl ?? directLink?.[2] ?? definition;
    const linkHref = destination === undefined ? undefined : linkDestination(destination);
    if (linkText && linkHref) {
      const localFile = /^(?:file:\/\/|(?:\/(?!\/)|[a-z]:[\\/]).*:\d+(?::\d+)?(?:-\d+(?::\d+)?)?$)/i.test(linkHref);
      if (localFile || (agent && !/^https?:\/\//i.test(linkHref))) return <code key={key} title={linkHref}>{linkText}</code>;
      const href = resolveWebLink === undefined ? linkHref.startsWith('/') ? `https://github.com${linkHref}` : linkHref : resolveWebLink(linkHref);
      if (!href) return <span key={key}>{bareUrl ?? `${linkText} (${linkHref})`}</span>;
      const words = bareUrl ?? linkWords(linkText, href);
      const reference = words.match(/^(.*) (#\d+)$/);
      const comment = resolveWebLink === undefined ? gitHubCommentLabel(href, repository) : null;
      const githubReference = resolveWebLink === undefined && !comment ? parseGitHubReference(href) : null;
      const urlLabel = /^https?:\/\//i.test(words);
      const showTitle = urlLabel || (agent && /#\d+$/.test(words));
      const mention = words.startsWith('@') && /^https:\/\/[a-z0-9-]+\.atlassian\.net\/jira\/people\/[^/?#]+$/i.test(href);
      // The label is already inside a link, so its own #numbers stay text.
      let label: ReactNode;
      if (comment && words === href) label = comment;
      else if (urlLabel && githubReference) label = <>{githubReference.owner}/{githubReference.repo} <small>#{githubReference.number}</small></>;
      else if (bareUrl) label = repository === ANY_REPOSITORY ? shortCommit(bareUrl) : bareUrl;
      else if (mention || (showTitle && !githubReference)) label = words.replace(/\\([!-/:-@[-`{-~])/g, '$1');
      else if (!agent && reference) label = <>{reference[1]} <small>{reference[2]}</small></>;
      else label = inline(words, `${key}-link`, definitions, undefined, agent, resolveWebLink);
      if (githubReference) return (
        <ReferenceLink key={key} reference={githubReference} showTitle={showTitle}>{label}</ReferenceLink>
      );
      if (agent) return <a key={key} href={href} target="_blank" rel="noreferrer">{label}</a>;
      return (
        <a key={key} className={mention ? 'md-mention' : undefined} href={href} onClick={event => {
          event.preventDefault();
          void openMarkdownLink(href, resolveWebLink);
        }}>
          {label}
        </a>
      );
    }
    if (referenceLink) return (
      <Fragment key={key}>
        [{inline(referenceLink[1], `${key}-reference-text`, definitions, repository, agent, resolveWebLink)}]
        {referenceLink[2] !== undefined && <>[{inline(referenceLink[2], `${key}-reference-label`, definitions, repository, agent, resolveWebLink)}]</>}
      </Fragment>
    );
    if (part.startsWith('@')) return <Named key={key} text={part} inWord={/[\p{L}\p{N}_./-]$/u.test(all[index - 1] ?? '')} />;
    if (agent) return <Fragment key={key}>{linkIssueNumbers(part, repository)}</Fragment>;
    // Unlike Markdown files, GitHub descriptions and comments keep every source line break.
    return <Fragment key={key}>{part.split('\n').map((line, lineIndex) => (
      <Fragment key={lineIndex}>{lineIndex > 0 && <br />}{linkIssueNumbers(line, repository)}</Fragment>
    ))}</Fragment>;
  });
}

/** A commit's address as GitHub shortens it, `owner/repo@3f2a91c`; any other stays whole. */
const shortCommit = (href: string): string => href.replace(/^https:\/\/github\.com\/([^/]+\/[^/]+)\/commit\/([0-9a-f]{40})$/i, (_href, repo: string, sha: string) => `${repo}@${shortSha(sha)}`);

const codeSnippetRequests = new Map<string, Promise<GitHubCodeSnippetDto | null>>();

function loadCodeSnippet(reference: GitHubCodePermalink) {
  return once(codeSnippetRequests, reference.href, () => window.bridge.fetchGitHubCodeSnippet({
    owner: reference.owner,
    repo: reference.repo,
    commit: reference.commit,
    path: reference.path,
    startLine: reference.startLine,
    endLine: reference.endLine,
  }).then(value => value.lines.length > 0 ? value : null));
}

function CodeReferenceBlock({ reference }: { reference: GitHubCodePermalink }) {
  const [snippet, setSnippet] = useState<GitHubCodeSnippetDto | null | undefined>();
  const { href, owner, repo, commit, path, startLine, endLine } = reference;
  const early = useReadEarly(href, true);

  useEffect(() => {
    if (!early) return;
    let current = true;
    setSnippet(undefined);
    void loadCodeSnippet({ href, owner, repo, commit, path, startLine, endLine }).then(value => {
      if (current) setSnippet(value);
    });
    return () => { current = false; };
  }, [commit, early, endLine, href, owner, path, repo, startLine]);

  return <CodeReferenceCard reference={reference} snippet={early ? snippet : null} />;
}

function dedentCodeReferenceLines(lines: GitHubCodeSnippetDto['lines']) {
  const contentLines = lines.filter(line => line.content.trim().length > 0);
  const commonIndent = contentLines.length === 0
    ? 0
    : Math.min(...contentLines.map(line => line.content.match(/^[\t ]*/)?.[0].length ?? 0));
  return commonIndent === 0
    ? lines
    : lines.map(line => ({ ...line, content: line.content.slice(commonIndent) }));
}

export function CodeReferenceCard({ reference, snippet }: {
  reference: GitHubCodePermalink;
  snippet: GitHubCodeSnippetDto | null | undefined;
}) {
  if (snippet === null) return <p>{inline(reference.href, 'code-reference-fallback')}</p>;
  const lines = snippet ? dedentCodeReferenceLines(snippet.lines) : [];
  const lineLabel = reference.startLine === reference.endLine
    ? `Line ${reference.startLine}`
    : `Lines ${reference.startLine}–${reference.endLine}`;
  const highlightJava = /\.java$/i.test(reference.path);
  const open = (event: MouseEvent<HTMLAnchorElement>) => {
    event.preventDefault();
    void window.bridge.openInAppBrowser(reference.href);
  };
  return (
    <div className="md-code-reference">
      <div className="md-code-reference__header">
        <a href={reference.href} title={`${reference.repo}/${reference.path}`} onClick={open}>
          {reference.repo}/{reference.path}
        </a>
        <span>{lineLabel} in <a href={reference.href} onClick={open}>{shortSha(reference.commit)}</a></span>
      </div>
      {snippet === undefined
        ? <Loading className="md-code-reference__status">Loading code…</Loading>
        : <div className="md-code-reference__source">
            {lines.map(line => (
              <pre key={line.number}>
                <span>{line.number}</span>
                {highlightJava
                  ? <code className="hljs" dangerouslySetInnerHTML={{ __html: coloredCode(line.content || ' ', 'java') }} />
                  : <code>{line.content || ' '}</code>}
              </pre>
            ))}
          </div>}
    </div>
  );
}

type ReferencePreview = GitHubReferencePreview;

const previewRequests = new Map<string, Promise<ReferencePreview | null>>();

// GitHub's names are no longer than this, and without an end a long row of dashes is read again from each one.
const ISSUE_NUMBER = /((?<![\p{L}\p{N}_&/])(?:[a-z0-9][a-z0-9-]{0,38}\/[a-z0-9_.-]{1,100})?#[1-9][0-9]*(?![\p{L}\p{N}_]))/iu;

/**
 * Text with every `#1234` linked, with its hover card, to that issue or pull request in `repository`.
 * An explicit `owner/repo#1234` names its own repository.
 * Every surface showing provider or agent text goes through here. In prose the link reads as the item's
 * icon, title and number; a `compact` one, inside a title that is already a heading, stays `#1234`.
 */
export function linkIssueNumbers(text: string, repository: string | null | undefined, compact = false): ReactNode[] {
  if (!repository || repository !== ANY_REPOSITORY && !repository.includes('/')) return [text];
  return text.split(ISSUE_NUMBER).map((part, index) => {
    if (index % 2 === 0) return part;
    const hash = part.lastIndexOf('#');
    const number = Number(part.slice(hash + 1));
    if (!Number.isSafeInteger(number) || hash === 0 && repository === ANY_REPOSITORY) return part;
    const fullPath = hash === 0 ? repository : part.slice(0, hash);
    const slash = fullPath.lastIndexOf('/');
    const referenceOwner = fullPath.slice(0, slash);
    const referenceRepo = fullPath.slice(slash + 1);
    return (
      // GitHub answers /issues/{number} for pull requests too, so the preview settles which one it is.
      <HostingReferenceLink key={`${index}:${referenceOwner}/${referenceRepo}#${number}`} icon={!compact} showTitle={!compact && index < 2 * MOST_EARLY} reference={{
        kind: 'issue', owner: referenceOwner, repo: referenceRepo, number, href: `https://github.com/${referenceOwner}/${referenceRepo}/issues/${number}`,
      }}>{part}</HostingReferenceLink>
    );
  });
}

function HostingReferenceLink({ reference, icon, showTitle, children }: { reference: GitHubReference; icon: boolean; showTitle: boolean; children: ReactNode }) {
  const { server } = useHostingPresentation();
  // In a chat it's read once it's pointed at, so until then nothing says whether the number is an issue's or a pull request's.
  const inChat = useContext(FromChat);
  if (server?.provider !== 'GITLAB') return <ReferenceLink reference={reference} icon={icon && !inChat} showTitle={showTitle}>{children}</ReferenceLink>;
  const href = `${server.webBaseUrl}/${reference.owner}/${reference.repo}/-/issues/${reference.number}`;
  return <a className="md-link" href={href} onClick={event => { event.preventDefault(); void window.bridge.openInAppBrowser(href); }}>{children}</a>;
}

export function GitHubReferenceLink({ href, children }: { href: string | null; children: ReactNode }) {
  const reference = href ? parseGitHubReference(href) : null;
  return reference
    ? <ReferenceLink reference={reference}>{children}</ReferenceLink>
    : href !== null && /^https?:\/\//i.test(href)
      ? <a className="md-link" href={href} onClick={event => { event.preventDefault(); void window.bridge.openInAppBrowser(href); }}>{children}</a>
      : <span className="md-link">{children}</span>;
}

function referenceKey(reference: GitHubReference): string {
  return `${reference.kind}:${reference.owner}/${reference.repo}#${reference.number}`.toLowerCase();
}

/** Share concurrent reads, but let the next hover see changes made since the last one. */
export function loadPreview(reference: GitHubReference): Promise<ReferencePreview | null> {
  const key = referenceKey(reference);
  const request = once(previewRequests, key, () => resolveGitHubReference(reference));
  void request.then(() => { if (previewRequests.get(key) === request) previewRequests.delete(key); });
  return request;
}

/** The card's fields, whichever half of the union GitHub answered a reference with. */
export function referenceCardItem(reference: GitHubReference, preview: ReferencePreview | null | undefined): ReferenceCardItem {
  const detail = preview?.kind === 'pull' ? preview.detail : null;
  const issue = preview?.kind === 'issue' ? preview.issue : null;
  const repo = `${reference.owner}/${reference.repo}`;
  return {
    type: (preview?.kind ?? reference.kind) === 'pull' ? 'pr' : 'issue',
    repo,
    number: reference.number,
    title: detail?.title ?? issue?.title ?? `${repo} #${reference.number}`,
    author: detail?.author ?? issue?.author ?? null,
    authorAvatarUrl: detail?.authorAvatarUrl,
    createdAt: detail?.createdAt,
    updatedAt: detail?.updatedAt ?? issue?.updatedAt,
    labels: detail ? detail.labels.map(label => label.name) : issue?.labels ?? [],
    chip: stateChip(detail?.mergedAt != null ? 'merged' : detail?.state ?? issue?.state, detail?.draft),
  };
}

/** `refresh` also reads on card opening when `load` stays true to show the reference's title. */
export function useReferencePreview(reference: GitHubReference, load: boolean, refresh = false): ReferencePreview | null | undefined {
  const [preview, setPreview] = useState<{ key: string; value: ReferencePreview | null }>();
  const { href, kind, number, owner, repo } = reference;
  const key = referenceKey(reference);
  const read = useCallback(() => {
    let current = true;
    void loadPreview({ href, kind, number, owner, repo }).then(value => {
      if (current) setPreview({ key, value });
    });
    return () => { current = false; };
  }, [href, key, kind, number, owner, repo]);
  useEffect(() => load ? read() : undefined, [load, read]);
  useEffect(() => refresh ? read() : undefined, [read, refresh]);
  return preview?.key === key ? preview.value : undefined;
}

/** The hover card of one issue or pull request reference, whatever shows the reference itself. */
export function ReferencePreviewCard({ id, hover, reference, preview, actions }: {
  id: string;
  hover: HoverCard;
  reference: GitHubReference;
  preview: ReferencePreview | null | undefined;
  actions?: ReactNode;
}) {
  const body = preview?.kind === 'pull' ? preview.detail.body : preview?.kind === 'issue' ? preview.issue.body : null;
  return (
    <ReferenceCard
      id={id}
      hover={hover}
      item={referenceCardItem(reference, preview)}
      body={preview === undefined
        ? <Loading className="p-0">Loading details…</Loading>
        : preview === null
          ? <span className="ref-card__muted">Details are unavailable.</span>
          : <MarkdownBody
              body={previewMarkdown(body) || 'No description provided.'}
              repository={`${reference.owner}/${reference.repo}`}
            />}
      actions={actions}
    />
  );
}

export function ReferenceLink({ reference, showTitle = false, icon = true, children }: {
  reference: GitHubReference;
  showTitle?: boolean;
  icon?: boolean;
  children: ReactNode;
}) {
  const previewId = useId();
  const hover = useHoverCard();
  const open = hover.anchor !== null;
  const fromChat = useContext(FromChat);
  const titled = useReadEarly(referenceKey(reference), showTitle && !fromChat);
  // A reference the reader passed over is never fetched; the hover delay and the shown title are the two reasons to.
  const preview = useReferencePreview(reference, open || titled, open);

  const kind = preview?.kind ?? reference.kind;
  const href = referenceHref(reference, kind);
  const title = preview?.kind === 'pull' ? preview.detail.title : preview?.kind === 'issue' ? preview.issue.title : null;
  const openReference = () => {
    hover.close();
    void openGitHubReference(reference, preview);
  };

  return <>
    <a
      className={`md-reference is-${kind}`}
      href={href}
      aria-describedby={open ? previewId : undefined}
      onMouseEnter={event => hover.show(event.currentTarget)}
      onMouseLeave={() => hover.hide()}
      onFocus={event => hover.show(event.currentTarget, 0)}
      onBlur={() => hover.hide()}
      onClick={event => {
        hover.close();
        // A surface that already took the click, like a task showing its own pull request in a panel, keeps it.
        if (event.defaultPrevented) return;
        event.preventDefault();
        event.stopPropagation();
        void openGitHubReference(reference, preview);
      }}
    >
      {icon && <ReferenceIcon pull={kind === 'pull'} />}
      {titled && title ? <>{title} <small>#{reference.number}</small></> : children}
    </a>
    <ReferencePreviewCard id={previewId} hover={hover} reference={reference} preview={preview}
      actions={<button className="sh-button" type="button" onClick={event => { event.stopPropagation(); openReference(); }}>
        Open <ArrowUpRight aria-hidden="true" />
      </button>} />
  </>;
}

function ReferenceIcon({ pull }: { pull: boolean }) {
  return pull
    ? <GitPullRequest size={14} aria-hidden="true" />
    : <CircleDot size={14} aria-hidden="true" />;
}

/** Common prefix and suffix lengths around the differing middle of two lines; null when they share neither. */
export function changedSpan(before: string, after: string): { prefix: number; suffix: number } | null {
  if (before === after) return null;
  const shortest = Math.min(before.length, after.length);
  let prefix = 0;
  while (prefix < shortest && before[prefix] === after[prefix]) prefix++;
  let suffix = 0;
  while (suffix < shortest - prefix && before[before.length - 1 - suffix] === after[after.length - 1 - suffix]) suffix++;
  return prefix + suffix > 0 ? { prefix, suffix } : null;
}

// GitHub lists every original line as removed and then every suggested line as added; it does not line-diff.
function SuggestedChange({ base, text }: { base: SuggestionBase; text: string }) {
  const removed = base.lines ?? [];
  // ponytail: a suggestion of exactly one blank line also reads as a deletion because code blocks keep joined text.
  const added = text === '' ? [] : text.split('\n');
  const spans = removed.length === added.length ? removed.map((line, index) => changedSpan(line, added[index])) : [];
  const row = (kind: 'add' | 'del', line: string, index: number) => {
    const span = spans[index];
    const middle = span ? line.slice(span.prefix, line.length - span.suffix) : '';
    return (
      <tr className={`md-suggestion__row is-${kind}`} key={`${kind}-${index}`}>
        <td className="md-suggestion__number">{base.startLine + index}</td>
        <td className="md-suggestion__code"><span>{kind === 'add' ? '+' : '−'}</span>{span
          ? <>{line.slice(0, span.prefix)}{middle && <mark>{middle}</mark>}{line.slice(line.length - span.suffix)}</>
          : line || ' '}</td>
      </tr>
    );
  };
  return (
    <div className="md-suggestion">
      <div className="md-suggestion__header">Suggested change</div>
      <div className="pull-diff-scroll">
        <table className="md-suggestion__rows" aria-label="Suggested change">
          <colgroup><col className="md-suggestion__number-column" /><col /></colgroup>
          <tbody>
            {removed.map((line, index) => row('del', line, index))}
            {added.map((line, index) => row('add', line, index))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

/** What one text has read from GitHub before anyone points at it. */
const ReadEarly = createContext<Set<string> | null>(null);
/** Each read is made as the reader, and a text can name hundreds: this many are read as it's drawn. A chat shows no more cards than this for a message either. */
const MOST_EARLY = 20;
const MOST_EARLY_IN_CHAT = 3;

/** Whether this one, when `wanted`, is among the first its text names. */
function useReadEarly(key: string, wanted: boolean): boolean {
  const read = useContext(ReadEarly);
  const most = useContext(FromChat) ? MOST_EARLY_IN_CHAT : MOST_EARLY;
  if (!wanted || read === null) return wanted;
  if (read.size < most) read.add(key);
  return read.has(key);
}

/** A text can nest thousands of quotes or details, too deep for a page to draw: past this many the rest is words. */
export const DEEPEST = 10;

/** The code one text shows, in its colors. Finding out which language some is in tries them all, so that's done for the first few only: a text can have thousands. */
const Colored = createContext<Map<string, string>>(new Map());
const MOST_GUESSED = 10;

/** In a group's chat, the usernames there, in lowercase, and the reader's own: an `@` before one of them names that person. */
export const PeopleInChat = createContext<{ names: ReadonlySet<string>; you: string } | null>(null);

/** An `@name`; one inside a word, as in an address, names nobody in a chat. */
function Named({ text, inWord }: { text: string; inWord: boolean }) {
  const people = useContext(PeopleInChat);
  const login = text.slice(1);
  if (people !== null && !inWord && people.names.has(login.toLowerCase())) return <Mention self={login.toLowerCase() === people.you}>{login}</Mention>;
  return people === null ? <span className="md-link">{text}</span> : <>{text}</>;
}

/** Somebody posted the words where others read them, so they hold nothing that only this Mac knows; or the words that stand there still while changed ones go out. */
const Posted = createContext<boolean | string>(false);
const GITHUB_PICTURE = /^(?:https:\/\/(?:[\w-]+\.)*(?:github\.com|githubusercontent\.com|githubassets\.com)\/|data:image\/)/;

/**
 * `to` is where the link it stands in goes. The hosting server's own pictures and GitHub's are drawn. Loading another site's tells it whatever
 * stands in the address, and an agent could be talked into writing there what it knows, so those are drawn in posted words only, and are links
 * in all others. One at a plain `http` address always is: this Mac would ask its own network, or itself.
 */
function Picture({ src, raw = src, alt, to }: { src: string; /** As the words name it. */ raw?: string; alt: string; to?: string }) {
  const { server } = useHostingPresentation();
  const posted = useContext(Posted), isPosted = typeof posted === 'string' ? posted.split(/[\s()<>"']+/).includes(src) : posted;
  const own = wordsPicture(raw, posted === true);
  // As the browser reads it, which passes over spaces and line breaks.
  const address = URL.parse(src)?.href ?? '';
  const isDrawn = GITHUB_PICTURE.test(address) || server && address.startsWith(`${server.webBaseUrl}/`) || isPosted && address.startsWith('https:');
  const inChat = useContext(FromChat);
  if (!inChat && own !== undefined && to === undefined) return <img className="md-image" src={own} alt={alt} />;
  if (!inChat && isDrawn) return <img className={to === undefined ? 'md-image' : undefined} src={src} alt={to === undefined ? alt : linkWords(alt, to)} />;
  const words = linkWords(alt || src, to ?? src);
  if (to !== undefined || address === '') return <>{words}</>;
  return <a href={src} onClick={event => { event.preventDefault(); void openMarkdownLink(src); }}>{words}</a>;
}

export default function MarkdownBody({ body, className = '', repository, resolveWebLink, suggestion, onTaskToggle, tasksDisabled = false, typed = false, posted = false }: {
  body: string;
  className?: string;
  repository?: string;
  /** Uses plain web links instead of GitHub enrichment; unresolved destinations stay text. */
  resolveWebLink?: WebLinkResolver;
  /** Renders ```suggestion blocks as a diff against these lines; without it they stay plain code. */
  suggestion?: SuggestionBase;
  onTaskToggle?: (taskIndex: number, checked: boolean) => void;
  tasksDisabled?: boolean;
  /**
   * Words from a chat, drawn as {@link FromChat} says: `List<String>` stays as typed instead of reading as HTML, and `owner/repo#12` and code
   * links work for any repository.
   */
  typed?: boolean;
  /** Words that somebody posted on GitHub or Jira, whose pictures load from any site. Of changed ones on their way there, the words as they were: only pictures from those load. */
  posted?: boolean | string;
}) {
  const { server, repository: workspaceRepository } = useHostingPresentation();
  const hostingLink = useMemo<WebLinkResolver | undefined>(() => server?.provider !== 'GITLAB' ? undefined : href => {
    try {
      const home = `${server.webBaseUrl}/${repository ?? workspaceRepository ?? ''}/`;
      // What was added to a comment counts from the project, though it looks like a path of the server.
      const url = new URL(href.startsWith('/uploads/') ? href.slice(1) : href, home);
      return url.protocol === 'https:' || url.protocol === 'http:' ? url.href : null;
    }
    catch { return null; }
  }, [repository, server, workspaceRepository]);
  const referenceRepository = resolveWebLink === undefined ? repository ?? (typed ? ANY_REPOSITORY : undefined) : undefined;
  resolveWebLink ??= hostingLink;
  const toggleTask = (event: ChangeEvent<HTMLDivElement>) => {
    if (!onTaskToggle || !(event.target instanceof HTMLInputElement)
        || event.target.dataset.markdownTask === undefined) return;
    const tasks = Array.from(event.currentTarget.querySelectorAll<HTMLInputElement>('input[data-markdown-task]'));
    const taskIndex = tasks.indexOf(event.target);
    if (taskIndex >= 0) onTaskToggle(taskIndex, event.target.checked);
  };
  const tasksInteractive = onTaskToggle !== undefined;
  // Callers rebuild the suggestion on every render, so its value, not its identity, decides a new parse.
  const suggestionKey = suggestion === undefined ? undefined : JSON.stringify(suggestion);
  // Parsing and highlighting cost far more than the render, and a long thread re-renders on every keystroke and poll.
  const blocks = useMemo(() => {
    const document = extractHttpLinkDefinitions(fenceIndentedCode(body));
    return <ReadEarly.Provider value={new Set()}><Colored.Provider value={new Map()}>
      <MarkdownBlocks markdown={typed ? document.body : htmlToMarkdown(document.body)} definitions={document.definitions} repository={referenceRepository} resolveWebLink={resolveWebLink}
        suggestion={suggestionKey === undefined ? undefined : JSON.parse(suggestionKey) as SuggestionBase}
        tasksInteractive={tasksInteractive} tasksDisabled={tasksDisabled} />
    </Colored.Provider></ReadEarly.Provider>;
  }, [body, typed, referenceRepository, resolveWebLink, suggestionKey, tasksInteractive, tasksDisabled]);
  const inChat = useContext(FromChat);
  return (
    <div className={`markdown-body ${className}`.trim()} onChange={toggleTask}>
      <FromChat.Provider value={typed || inChat}><Posted.Provider value={posted}>{blocks}</Posted.Provider></FromChat.Provider>
    </div>
  );
}

function MarkdownBlocks({ markdown, definitions, repository, resolveWebLink, suggestion, tasksInteractive, tasksDisabled, depth = 0 }: {
  markdown: string;
  definitions: ReadonlyMap<string, string>;
  repository?: string;
  resolveWebLink?: WebLinkResolver;
  suggestion?: SuggestionBase;
  tasksInteractive: boolean;
  tasksDisabled: boolean;
  /** How many quotes, alerts and details it stands in. */
  depth?: number;
}) {
  const inChat = useContext(FromChat);
  const colored = useContext(Colored);
  const blocks: Block[] = depth < DEEPEST ? markdownBlocks(markdown, repository) : [{ kind: 'paragraph', text: markdown }];
  return <>
      {blocks.map((block, index) => {
        const key = `${block.kind}-${index}`;
        if (block.kind === 'heading') {
          const Heading = `h${block.level}` as keyof React.JSX.IntrinsicElements;
          return <Heading key={key}>{inline(block.text, key, definitions, repository, false, resolveWebLink)}</Heading>;
        }
        if (block.kind === 'paragraph') return <p key={key}>{inline(block.text, key, definitions, repository, false, resolveWebLink)}</p>;
        if (block.kind === 'task') return (
          <p key={key} className="md-task"><label><input type="checkbox" checked={block.checked}
            disabled={!tasksInteractive || tasksDisabled} readOnly={!tasksInteractive}
            data-markdown-task={tasksInteractive ? '' : undefined}
            onChange={tasksInteractive ? () => {} : undefined} /> {inline(block.text, key, definitions, repository, false, resolveWebLink)}</label></p>
        );
        if (block.kind === 'code') {
          if (!inChat && block.language.toLowerCase() === 'mermaid') return <MermaidDiagram source={block.text} key={key} />;
          if (suggestion && block.language.toLowerCase() === 'suggestion') return <SuggestedChange base={suggestion} text={block.text} key={key} />;
          const isMarkdown = /^(?:md|markdown)$/i.test(block.language);
          const language = block.language.toLowerCase();
          const code = `${language}\n${block.text}`;
          const html = colored.get(code) ?? coloredCode(block.text, language, !inChat && colored.size < MOST_GUESSED);
          colored.set(code, html);
          return (
            <div className="md-code-block" key={key}>
              {!isMarkdown && <span>{block.language || 'Plain text'}</span>}
              <pre><code className="hljs" data-language={block.language}
                dangerouslySetInnerHTML={{ __html: html }} /></pre>
            </div>
          );
        }
        if (block.kind === 'code-reference') return <CodeReferenceBlock reference={block.reference} key={key} />;
        if (block.kind === 'alert') {
          const label = block.label.toLowerCase();
          const Icon = ALERT_ICONS[label] ?? Info;
          return (
            <aside className={`md-alert is-${label}`} key={key}>
              <strong><Icon size={16} aria-hidden="true" />{block.label[0]}{label.slice(1)}</strong>
              <MarkdownBlocks markdown={fenceIndentedCode(block.text)} definitions={definitions} repository={repository} resolveWebLink={resolveWebLink}
                tasksInteractive={false} tasksDisabled={tasksDisabled} depth={depth + 1} />
            </aside>
          );
        }
        if (block.kind === 'details') return (
          <details className="md-details" key={key}>
            <summary>{inline(block.summary, key, definitions, repository, false, resolveWebLink)}</summary>
            <div className="markdown-body">
              <MarkdownBlocks markdown={block.text} definitions={definitions} repository={repository} resolveWebLink={resolveWebLink}
                suggestion={suggestion} tasksInteractive={tasksInteractive} tasksDisabled={tasksDisabled} depth={depth + 1} />
            </div>
          </details>
        );
        if (block.kind === 'table') return (
          <div className="md-table-scroll" key={key}>
            <table>
              <thead><tr>{block.headers.map((header, cellIndex) => (
                <th key={`${key}-header-${cellIndex}`} style={{ textAlign: block.aligns[cellIndex] }}>{inline(header, `${key}-header-${cellIndex}`, definitions, repository, false, resolveWebLink)}</th>
              ))}</tr></thead>
              <tbody>{block.rows.map((row, rowIndex) => (
                <tr key={`${key}-row-${rowIndex}`}>{row.map((cell, cellIndex) => (
                  <td key={`${key}-row-${rowIndex}-${cellIndex}`} style={{ textAlign: block.aligns[cellIndex] }}>{inline(cell, `${key}-row-${rowIndex}-${cellIndex}`, definitions, repository, false, resolveWebLink)}</td>
                ))}{/* One for all it leaves out: a row of one cell under a thousand headers would make a thousand. */
                  row.length < block.headers.length && <td colSpan={block.headers.length - row.length} />}</tr>
              ))}</tbody>
            </table>
          </div>
        );
        if (block.kind === 'quote') return (
          <blockquote key={key}><MarkdownBlocks markdown={fenceIndentedCode(block.text)} definitions={definitions} repository={repository} resolveWebLink={resolveWebLink}
            tasksInteractive={false} tasksDisabled={tasksDisabled} depth={depth + 1} /></blockquote>
        );
        if (block.kind === 'rule') return <hr key={key} />;
        const List = block.ordered ? 'ol' : 'ul';
        return <List key={key} start={block.start}>{block.items.map((item, itemIndex) => (
          <li key={`${key}-${itemIndex}`}>{inline(item, `${key}-${itemIndex}`, definitions, repository, false, resolveWebLink)}</li>
        ))}</List>;
      })}
    </>;
}
