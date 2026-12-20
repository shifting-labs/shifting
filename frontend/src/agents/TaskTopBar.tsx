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
import { CodeXml, Eye, MessagesSquare, Network, X } from 'lucide-react';
import { WorkStatus } from '@shifting/ui/slate';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { openFindings, reviewStatus } from '../pulls/agent-review/model';
import { moveTab } from '../tabNavigation';
import '../css/top-bar.css';

export type PanelExtra = { key: string; label: string; count: number; running?: boolean; onClose: () => void };
export type Reviewer = { tip: string; findings?: number; dot?: 'reviewing' | 'failed'; onOpen?: () => void };

/** A pull request can have a development task and a review. Only then does the task side say which one it shows, and switches between them. */
export function TaskRoles({ shown, onOpenDevelopment, reviewer }: { shown: 'development' | 'review'; onOpenDevelopment?: () => void; reviewer: Reviewer }): React.JSX.Element {
  return <div className="task-roles" role="group" aria-label="Tasks">
    <button type="button" className="task-role" aria-pressed={shown === 'development'} title="The development task" onClick={onOpenDevelopment}><CodeXml aria-hidden="true" />Dev</button>
    <button type="button" className="task-role" aria-pressed={shown === 'review'} title={reviewer.tip} aria-label={reviewer.tip} onClick={reviewer.onOpen}>
      <Eye aria-hidden="true" />Review
      {reviewer.findings !== undefined && reviewer.findings > 0 && <span className="task-role__count">{reviewer.findings}</span>}
      {reviewer.dot !== undefined && <WorkStatus status={reviewer.dot === 'failed' ? 'failed' : 'running'} label={reviewer.dot === 'failed' ? 'Review failed' : 'Reviewing'} />}
    </button>
  </div>;
}

/** The review a pull request or its task has, as the task side names it. */
export function reviewerOf(review: AgentReviewDto, onOpen?: () => void): Reviewer {
  const view = reviewStatus(review);
  return {
    tip: `Review · ${view.chip ?? view.label}`,
    findings: view.busy ? undefined : openFindings(review).filter(finding => finding.state === 'OPEN').length,
    dot: view.busy ? 'reviewing' : view.tone === 'danger' ? 'failed' : undefined,
    onOpen,
  };
}

/** A view the conversation opened, such as Subagents or Discussions: icon and count, closed by its × or Backspace. Both pages draw this one. */
export function PanelExtraTab({ extra, active, onSelect }: { extra: PanelExtra; active: boolean; onSelect: () => void }): React.JSX.Element {
  return <span className={`tb-extra${active ? ' is-active' : ''}`}>
    <button type="button" role="tab" className="tb-view" aria-selected={active} aria-label={extra.label} tabIndex={active ? 0 : -1}
      title={extra.count > 0 ? `${extra.label} · ${extra.count}` : extra.label} onClick={onSelect}
      onKeyDown={event => {
        if (event.key === 'Backspace' || event.key === 'Delete') { event.preventDefault(); extra.onClose(); }
        else moveTab(event);
      }}>
      {extra.key === 'agents' ? <Network aria-hidden="true" /> : <MessagesSquare aria-hidden="true" />}
      {extra.count > 0 && <span>{extra.count}</span>}
      {extra.running === true && <WorkStatus className="tb-status" status="running" />}
    </button>
    <button type="button" className="tb-extra__close" aria-label={`Close ${extra.label}`} title={`Close ${extra.label}`} onClick={extra.onClose}><X aria-hidden="true" /></button>
  </span>;
}
