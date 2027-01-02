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
import { Button } from '@shifting/ui/slate';
import { Hand, ShieldCheck } from 'lucide-react';
import { Fragment, type ReactNode } from 'react';
import { withHiddenMarks } from '../hiddenMarks';
import type { AgentApprovalDecision } from '../types';
import { approvalDecisions } from './model';
import { agentDisplayName, ROOT_AGENT, type ApprovalBlock } from './transcript';
import '../css/write-card.css';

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

/** The command as it would run. A line breaks between two words, and after what ends a command. Those breaks are only drawn, so a copy of it still runs. */
function Command({ text }: { text: string }): React.JSX.Element {
  return <pre className="agt-code approval-card__command">{withHiddenMarks(text).split('\n').map((line, row) => <Fragment key={row}>{row > 0 && '\n'}{commandParts(line).map((words, at) =>
    <span className="approval-card__part" key={at}>{words.map((word, index) => word.trim() === '' ? word : <span key={index}>{word}</span>)}</span>)}</Fragment>)}</pre>;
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
    {block.detail !== '' && <Command text={block.detail} />}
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
