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
import { Button, TimelineQuote } from '@shifting/ui/slate';
import { Hand, ShieldCheck } from 'lucide-react';
import { Fragment, type ReactNode } from 'react';
import { withHiddenMarks } from '../hiddenMarks';
import type { AgentApprovalDecision } from '../types';
import { approvalDecisions } from './model';
import { agentDisplayName, ROOT_AGENT, type ApprovalBlock } from './transcript';
import '../css/write-card.css';

// What shows nothing: blanks of any width, control characters, and the empty one of the Braille patterns.
const EMPTY = /^[\p{Zs}\p{Cc}\u2800]*$/u;
// Code indents and lines up by less.
const GAP = /([\p{Zs}\p{Cc}\u2800]{40,})/u;

type Shown = { text: string; gap?: boolean };

/**
 * The text by its lines, with what could hide the rest of it said in words: a hidden character by its number, three empty lines or more and a long
 * gap by their length. `HiddenMarks` in the backend does the same for an iPhone.
 */
export function shownRows(text: string): Shown[][] {
  const lines = withHiddenMarks(text).split('\n'), rows: Shown[][] = [];
  for (let at = 0; at < lines.length; at++) {
    let empty = 0;
    while (at + empty < lines.length && EMPTY.test(lines[at + empty])) empty++;
    if (empty >= 3) {
      rows.push([{ text: `… ${empty} empty lines …`, gap: true }]);
      at += empty - 1;
    }
    else rows.push(lines[at].split(GAP).map((part, index) => index % 2 === 0 ? { text: part } : { text: ` … ${[...part].length} spaces … `, gap: true }).filter(part => part.text !== ''));
  }
  return rows;
}

/** A shell's word: what stands in quotation marks belongs to it, blanks and all. */
const WORDS = /\s+|(?:"(?:\\.|[^"\\])*"|'[^']*'|\\.|\S)+/g;
/** A word that ends a command, with another one after it. */
const JOINS = /^(?:&&|\|\|)$|(?<!\\);$/;

/** One line of a script as the words of each command in it, with the blanks between them, so nothing of it is lost. */
export function commandParts(line: string): string[][] {
  const parts: string[][] = [[]];
  let ended = false;
  for (const [word] of line.matchAll(WORDS)) {
    const blank = word.trim() === '';
    if (ended && !blank) parts.push([]);
    ended = blank ? ended : JOINS.test(word);
    parts[parts.length - 1].push(word);
  }
  return parts;
}

const plain = (row: Shown[]): ReactNode => row.map(({ text, gap }, at) => gap === true ? <span className="asked-text__gap" key={at}>{text}</span> : text);

/** A line of a command as it would run. It breaks between two words, and after what ends a command. Those breaks are only drawn, so a copy of it still runs. */
const command = (row: Shown[]): ReactNode => row.some(({ gap }) => gap) ? <span className="asked-text__part">{plain(row)}</span>
  : commandParts(row.map(({ text }) => text).join('')).map((words, at) =>
    <span className="asked-text__part" key={at}>{words.map((word, index) => word.trim() === '' ? word : <span key={index}>{word}</span>)}</span>);

/**
 * What an agent asks to run or to send, on every card that answers it. Nobody may allow what they weren't shown, so text too long to show at once
 * fades and says how many lines follow, right over the answer, and opens.
 */
export function AskedText({ kind, text }: { kind: 'command' | 'input' | 'words'; text: string }): React.JSX.Element {
  return <TimelineQuote lines={10} more="Show all of it" className={`asked-text is-${kind}`}>
    {shownRows(text).map((row, at) => <Fragment key={at}>{at > 0 && '\n'}{kind === 'command' ? command(row) : plain(row)}</Fragment>)}
  </TimelineQuote>;
}

/** Asks before an agent does what it may not do by itself: what it is about, what would run, then the answer. */
export function ApprovalCard({ block, left, sent, failure, children, onDecide }: {
  block: ApprovalBlock;
  /** How long the agent still waits. */
  left: ReactNode;
  /** The answer on its way: its button waits, and the others can't be pressed. */
  sent: AgentApprovalDecision | null;
  /** Why the last answer did not get through. */
  failure: ReactNode;
  /** What the Assistant would say. */
  children?: ReactNode;
  onDecide: (decision: AgentApprovalDecision) => void;
}): React.JSX.Element {
  const outside = block.approvalKind === 'COMMAND' && !block.sandboxed;
  const decisions = approvalDecisions(block);
  return <div className="approval-card agt-appr" role="group" aria-label={`Approval: ${block.title}`}>
    <header>
      {outside ? <span className="agt-icon is-warn" role="img" aria-label="Runs outside the sandbox"
        title="Runs outside the sandbox. Answer with these buttons; it can't be allowed by words."><Hand /></span>
        : <span className="agt-icon is-warn" aria-hidden="true"><ShieldCheck /></span>}
      <span className="approval-card__title">{block.title}</span>
      {block.agent !== ROOT_AGENT && <small>{agentDisplayName(block.agent)}</small>}
      {left}
    </header>
    {block.detail !== '' && <AskedText kind="command" text={block.detail} />}
    {block.detail === '' && block.approvalKind === 'FILE_CHANGE' && <p>It doesn’t say which files; the step above may show them.</p>}
    {block.scope.length > 0 && <p>Needs {block.scope.join(', ')}</p>}
    {children}
    {decisions.length > 0 && <footer>
      {decisions.map(({ offered, decision, label }) => <Button key={offered} type="button" variant={decision === 'ALLOW' ? 'default' : decision === 'DENY' ? 'ghost' : 'outline'}
        aria-label={`${label}: ${block.title}`} pending={sent === decision} disabled={sent !== null && sent !== decision} onClick={() => onDecide(decision)}>{label}</Button>)}
      {failure}
    </footer>}
    {!block.actionable && <p>Waiting on the provider</p>}
  </div>;
}
