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
import { useEffect, useMemo, useState } from 'react';
import type { ContextLogLine } from '@shifting/ui/slate';
import { memberLabel, shellCommand } from '../agents/AgentConversation';
import type { AgentEventEnvelope } from '../agents/events';
import { activitySummary, projectTranscript, type ActivityMember } from '../agents/transcript';
import type { DecisionEventDto, TimelineEntry } from '../types';
import { stepTime } from './today';

function step(member: ActivityMember): string {
  if (member.kind === 'command') {
    const command = shellCommand(member.command) || memberLabel(member);
    if (member.exitCode !== null) return `${command} · exit ${member.exitCode}`;
    return member.state === 'FAILED' ? `${command} · failed` : command;
  }
  return member.kind === 'tool' && member.state === 'FAILED' ? `${memberLabel(member)} · failed` : memberLabel(member);
}

/** One line of the task's log as Slate's question context lists it: the agent's own words, or one thing it did. */
export type LogLine = {
  id: string; at: string; kind: 'message' | 'command' | 'read' | 'edit' | 'search' | 'tool'; text: string;
  result?: string; additions?: number; deletions?: number; status?: 'ok' | 'failed' | 'running';
};

function line(member: ActivityMember, at: string): LogLine {
  const base = { id: `log:${member.id}`, at };
  if (member.kind === 'file') return { ...base, kind: 'edit', text: member.path, additions: member.added, deletions: member.removed };
  const failed = member.state === 'FAILED' || (member.kind === 'command' && member.exitCode !== null && member.exitCode !== 0);
  const running = member.state === 'STARTED' || member.state === 'PROGRESS';
  const status = failed ? 'failed' : running ? 'running' : undefined;
  if (member.kind === 'tool') return { ...base, kind: 'tool', text: toolWords(memberLabel(member)), status };
  const [action] = member.actions;
  const result = member.exitCode !== null && member.exitCode !== 0 ? `exit ${member.exitCode}` : undefined;
  // A command that only reads a file or searches is listed as that, as the task's own page names it.
  if (member.actions.length === 1 && action.kind === 'READ' && action.path !== null) return { ...base, kind: 'read', text: action.path, status, result };
  if (member.actions.length === 1 && action.kind === 'SEARCH' && action.query !== null) return { ...base, kind: 'search', text: `“${action.query}”`, status, result };
  return { ...base, kind: 'command', text: shellCommand(member.command) || memberLabel(member), status, result };
}

/** Task messages, approvals and final answers come from the durable timeline. Add the work between them without replaying controls or output. */
export function taskActivity(events: AgentEventEnvelope[]): TimelineEntry[] {
  return activityOf(events).rows;
}

/** The same work line by line, for a question's context. */
export function taskLog(events: AgentEventEnvelope[]): LogLine[] {
  return activityOf(events).lines;
}

/** Words people use for a tool's raw name, which reads like code: `read_pull_request_ci` is "Read pull request CI". Other labels stay. */
export function toolWords(label: string): string {
  if (!/^[a-z][a-z0-9]*(?:_[a-z0-9]+)+$/.test(label)) return label;
  const words = label.split('_').map(word => SHORT.has(word) ? word.toUpperCase() : word).join(' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}

const SHORT = new Set(['ci', 'pr', 'api', 'url', 'id', 'mcp', 'json', 'html', 'http', 'sha', 'ui']);

/** A log line of the task, as the question's context lists it. */
export const contextLine = ({ at, kind, text, result, additions, deletions, status }: LogLine): ContextLogLine =>
  ({ time: stepTime(at), dateTime: at, kind, text, result, additions, deletions, status });

/** The activity rows, and the same work line by line. */
function activityOf(events: AgentEventEnvelope[]) {
  const times = new Map(events.map(event => [event.eventId, event.occurredAt]));
  const rows: TimelineEntry[] = [];
  const lines: LogLine[] = [];
  const turns = projectTranscript(events);
  for (const turn of turns) {
    for (const block of turn.blocks) {
      const at = times.get(block.id);
      if (!at) continue;
      const id = `activity:${block.id}`;
      if (block.kind === 'activity') {
        rows.push({ id, at, label: activitySummary(block.members), text: block.members.map(step).join('\n') });
        lines.push(...block.members.map(member => line(member, times.get(member.id) ?? at)));
      }
      else if (block.kind === 'text' && block.role !== 'reasoning' && block.text.trim()) {
        rows.push({ id, at, label: block.role === 'planText' ? 'Plan' : 'Agent update', text: block.text });
        lines.push({ id: `log:${block.id}`, at, kind: 'message', text: block.role === 'planText' ? 'Updated its plan' : block.text });
      }
      else if (block.kind === 'plan') {
        rows.push({ id, at, label: 'Plan', text: block.steps.map((item, index) => `${index + 1}. ${item.text}`).join('\n') });
        lines.push({ id: `log:${block.id}`, at, kind: 'message', text: 'Updated its plan' });
      }
    }
  }
  return { rows, lines };
}

/** Only an expanded timeline reads the selected task's log. Join pages before grouping steps that straddle a page boundary. */
export function useTaskActivity({ taskId, reviewId }: DecisionEventDto) {
  const [events, setEvents] = useState<AgentEventEnvelope[]>([]);
  const [pageRequest, setPageRequest] = useState<{ before?: string }>({});
  const [cursor, setCursor] = useState<string | null>(null);
  const [error, setError] = useState(false);
  const [loading, setLoading] = useState(false);
  useEffect(() => {
    if (taskId === null) return;
    const { before } = pageRequest;
    let live = true;
    const load = async () => {
      setLoading(true);
      try {
        const page = reviewId === null ? await window.bridge.readAgentHistory(taskId, before) : await window.bridge.readAgentReviewHistory(reviewId, taskId, before);
        if (!live) return;
        setEvents(current => before === undefined ? page.events : [...page.events, ...current]);
        setCursor(page.beforeCursor);
        setError(false);
      }
      catch { if (live) setError(true); }
      finally { if (live) setLoading(false); }
    };
    void load();
    return () => { live = false; };
  }, [taskId, reviewId, pageRequest]);
  const { rows, lines } = useMemo(() => activityOf(events), [events]);
  return { rows, lines, error, loading, earlier: cursor === null || loading ? null : () => setPageRequest({ before: cursor }) };
}
