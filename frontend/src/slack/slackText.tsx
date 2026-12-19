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
import { Mention } from '@shifting/ui/slate';
import { useState, type ReactNode } from 'react';

/** One piece of a Slack message, as Slack's mrkdwn marks it up. */
export type SlackPiece =
  | { kind: 'text'; text: string }
  /** `self` names the reader. */
  | { kind: 'mention'; text: string; self?: boolean }
  | { kind: 'link'; text: string; url: string }
  | { kind: 'code'; text: string };

export type SlackBlock =
  | { kind: 'paragraph'; pieces: SlackPiece[] }
  | { kind: 'quote'; pieces: SlackPiece[] }
  | { kind: 'pre'; text: string };

const ENTITIES: Record<string, string> = { '&lt;': '<', '&gt;': '>', '&amp;': '&' };
const decode = (text: string) => text.replace(/&(lt|gt|amp);/g, entity => ENTITIES[entity]);

/**
 * Reads a message's mrkdwn into blocks: fenced code, quoted lines and paragraphs. Bold, italics and strikes show as plain words,
 * since cards keep one weight. `names` names users a mention gives only by id; `me` is the reader's id.
 */
export function slackBlocks(text: string, names: Record<string, string> = {}, me: string | null = null): SlackBlock[] {
  const blocks: SlackBlock[] = [];
  const parts = text.split('```');
  parts.forEach((part, index) => {
    if (index % 2 === 1) {
      blocks.push({ kind: 'pre', text: decode(part.replace(/^\n/, '').replace(/\n$/, '')) });
      return;
    }
    let paragraph: string[] = [];
    let quote: string[] = [];
    const flush = () => {
      if (paragraph.length > 0) blocks.push({ kind: 'paragraph', pieces: slackPieces(paragraph.join('\n'), names, me) });
      if (quote.length > 0) blocks.push({ kind: 'quote', pieces: slackPieces(quote.join('\n'), names, me) });
      paragraph = [];
      quote = [];
    };
    for (const line of part.split('\n')) {
      const quoted = /^&gt; ?|^> ?/.exec(line);
      if (quoted !== null) {
        if (paragraph.length > 0) flush();
        quote.push(line.slice(quoted[0].length));
      }
      else if (line.trim() === '') flush();
      else {
        if (quote.length > 0) flush();
        paragraph.push(line);
      }
    }
    flush();
  });
  return blocks;
}

/** Splits inline mrkdwn: mentions, channel and group references, links and code. */
export function slackPieces(text: string, names: Record<string, string> = {}, me: string | null = null): SlackPiece[] {
  const pieces: SlackPiece[] = [];
  const pattern = /<([^<>]+)>|`([^`\n]+)`/g;
  let at = 0;
  for (let match = pattern.exec(text); match !== null; match = pattern.exec(text)) {
    if (match.index > at) pieces.push(plain(text.slice(at, match.index)));
    pieces.push(match[2] !== undefined ? { kind: 'code', text: decode(match[2]) } : reference(match[1], names, me));
    at = pattern.lastIndex;
  }
  if (at < text.length) pieces.push(plain(text.slice(at)));
  return pieces;
}

function plain(text: string): SlackPiece {
  // Emphasis marks only change the weight or slant, which a card keeps the same.
  return { kind: 'text', text: decode(text.replace(/(^|[\s(])[*_~]([^*_~\n]+)[*_~](?=$|[\s.,;:!?)])/g, '$1$2')) };
}

function reference(inner: string, names: Record<string, string>, me: string | null): SlackPiece {
  const [target, label] = inner.split('|', 2);
  if (target.startsWith('@')) {
    const id = target.slice(1);
    return { kind: 'mention', text: `@${label ?? names[id] ?? id}`, ...(id === me ? { self: true } : {}) };
  }
  if (target.startsWith('#')) return { kind: 'mention', text: `#${label ?? target.slice(1)}` };
  if (target.startsWith('!subteam^')) {
    const name = label ?? names[target.slice('!subteam^'.length)];
    return { kind: 'mention', text: name === undefined ? '@group' : name.startsWith('@') ? name : `@${name}` };
  }
  if (target.startsWith('!')) return { kind: 'mention', text: `@${label ?? target.slice(1)}` };
  const url = decode(target);
  return /^https?:\/\//.test(url) ? { kind: 'link', url, text: decode(label ?? url) } : { kind: 'text', text: decode(`<${inner}>`) };
}

function pieceNodes(pieces: SlackPiece[]): ReactNode[] {
  return pieces.map((piece, index) => {
    switch (piece.kind) {
      case 'text': return piece.text;
      case 'mention': return <Mention key={index} self={piece.self} channel={piece.text.startsWith('#')}>{piece.text.slice(1)}</Mention>;
      case 'code': return <code key={index}>{piece.text}</code>;
      case 'link': return <a key={index} href={piece.url} target="_blank" rel="noreferrer">{piece.text}</a>;
    }
  });
}

/** Code longer than this many lines shows its first ones until asked, so a pasted log never makes a card a page long. */
const SHOWN_CODE_LINES = 8;

export function SlackCode({ text }: { text: string }) {
  const [open, setOpen] = useState(false);
  const lines = text.split('\n');
  const folded = !open && lines.length > SHOWN_CODE_LINES + 2;
  return <>
    <pre>{folded ? lines.slice(0, SHOWN_CODE_LINES).join('\n') : text}</pre>
    {folded && <button type="button" className="slack-more" onClick={() => setOpen(true)}>{`${lines.length - SHOWN_CODE_LINES} more lines`}</button>}
    {open && <button type="button" className="slack-more" onClick={() => setOpen(false)}>Fold code</button>}
  </>;
}

/** A Slack message in its sender's words, laid out as the card shows text; `me` names the reader. */
export function SlackText({ text, names, me = null }: { text: string; names?: Record<string, string>; me?: string | null }) {
  return (
    <div className="slack-text">
      {slackBlocks(text, names, me).map((block, index) => block.kind === 'pre'
        ? <SlackCode key={index} text={block.text} />
        : block.kind === 'quote' ? <blockquote key={index}>{pieceNodes(block.pieces)}</blockquote> : <p key={index}>{pieceNodes(block.pieces)}</p>)}
    </div>
  );
}
