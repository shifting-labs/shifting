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

import React, { Children, Fragment, cloneElement, isValidElement, memo } from 'react';
import { DEEPEST, inline, markdownBlocks } from '../pulls/MarkdownBody';
import MermaidDiagram from '../pulls/MermaidDiagram';
import { answerCode } from './answerCode';

/** A cell's words, where a long name in code wraps after one of its parts: "clicks_by_region_" and "and_hour". */
const breakable = (cell: React.ReactNode): React.ReactNode => Children.map(cell, each =>
  isValidElement<{ children?: React.ReactNode }>(each) && each.type === 'code' && typeof each.props.children === 'string'
    ? cloneElement(each, undefined, each.props.children.split(/(?<=_)/).map((part, at) => <Fragment key={at}>{at > 0 && <wbr />}{part}</Fragment>)) : each);

/** A discussion attaches its footer to the block containing the quoted passage. */
export type MarkdownBlock = { node: React.ReactNode; text: string };

export function renderMarkdownBlocks(text: string, repository?: string | null, depth = 0): MarkdownBlock[] {
  if (depth >= DEEPEST) return [{ node: <p key={0}>{text}</p>, text }];
  return markdownBlocks(text.replace(/\r\n?/g, '\n'), repository ?? undefined).map((block, key, blocks) => {
    const marks = (source: string) => inline(source, String(key), undefined, repository ?? undefined, true);
    switch (block.kind) {
      case 'paragraph': {
        const source = block.text.replaceAll('\n', ' ');
        return { node: <p key={key}>{marks(source)}</p>, text: source };
      }
      case 'heading': {
        const Heading = `h${Math.min(block.level, 4)}` as 'h1' | 'h2' | 'h3' | 'h4';
        return { node: <Heading key={key}>{marks(block.text)}</Heading>, text: block.text };
      }
      case 'code': return { node: block.language.toLowerCase() === 'mermaid'
        ? <MermaidDiagram source={block.text} key={key} />
        // Only the last fence can still be open.
        : answerCode(block.text, block.language, key, key < blocks.length - 1 || /(?:```|~~~)\s*$/.test(text)), text: block.text };
      case 'quote': return { node: <blockquote key={key}>{marks(block.text)}</blockquote>, text: block.text };
      case 'task': return { node: <ul key={key}><li className="agt-md__task"><input type="checkbox" checked={block.checked} disabled
        aria-label={block.text} /><span>{marks(block.text)}</span></li></ul>, text: block.text };
      case 'list': {
        const List = block.ordered ? 'ol' : 'ul';
        return { node: <List key={key} start={block.start}>{block.items.map((item, index) => <li key={index}>{marks(item)}</li>)}</List>, text: block.items.join(' ') };
      }
      case 'table': {
        const figure = (column: number) => block.aligns[column] === 'right' ? 'is-figure' : undefined;
        return { node: <div className="agt-md__table" key={key}><table>
          <thead><tr>{block.headers.map((header, cell) => <th key={cell} className={figure(cell)} style={{ textAlign: block.aligns[cell] }}>{marks(header)}</th>)}</tr></thead>
          <tbody>{block.rows.map((row, index) => <tr key={index}>{row.map((cell, column) =>
            <td key={column} className={figure(column) ?? (/\S{40}/.test(cell) ? 'is-long' : undefined)} style={{ textAlign: block.aligns[column] }}>{breakable(marks(cell))}</td>)}</tr>)}</tbody>
        </table></div>, text: [block.headers, ...block.rows].flat().join(' ') };
      }
      case 'details': return { node: <details key={key}><summary>{marks(block.summary)}</summary>{markdownContent(block.text, repository, depth + 1)}</details>,
        text: `${block.summary} ${block.text}` };
      case 'alert': return { node: <blockquote key={key}><strong>{block.label}</strong>{markdownContent(block.text, repository, depth + 1)}</blockquote>, text: block.text };
      case 'code-reference': return { node: <p key={key}>{marks(block.reference.href)}</p>, text: block.reference.href };
      case 'rule': return { node: <hr key={key} />, text: '' };
    }
  });
}

// Discussion highlighting walks the rendered children, including nested details and alerts.
function markdownContent(text: string, repository?: string | null, depth = 0): React.JSX.Element {
  return <div className="agt-md">{renderMarkdownBlocks(text, repository, depth).map(block => block.node)}</div>;
}

const AgentMarkdown = memo(function AgentMarkdown({ text, repository }: {
  text: string;
  repository?: string | null;
}): React.JSX.Element {
  return markdownContent(text, repository);
});

export function renderMarkdown(text: string, repository?: string | null): React.ReactNode {
  return <AgentMarkdown text={text} repository={repository} />;
}

/** Agents write Markdown, but a card's headline is plain text: code keeps its characters, bold marks and link targets go, even where a clip cut a pair. */
export function plainLine(text: string): string {
  return text.split(/`([^`\n]+)`/).map((part, index) => index % 2 === 1 ? part : part.replace(/\*\*|\[([^\]\n]+)\]\([^)\s]+\)/g, (_, label?: string) => label ?? '')).join('');
}
