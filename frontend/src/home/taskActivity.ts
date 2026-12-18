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
import { memberLabel, shellCommand } from '../agents/AgentConversation';
import type { AgentEventEnvelope } from '../agents/events';
import { activitySummary, projectTranscript, type ActivityMember } from '../agents/transcript';
import type { DecisionEventDto, TimelineEntry } from '../types';

function step(member: ActivityMember): string {
  if (member.kind === 'command') {
    const command = shellCommand(member.command) || memberLabel(member);
    if (member.exitCode !== null) return `${command} · exit ${member.exitCode}`;
    return member.state === 'FAILED' ? `${command} · failed` : command;
  }
  return member.kind === 'tool' && member.state === 'FAILED' ? `${memberLabel(member)} · failed` : memberLabel(member);
}

/** Task messages, approvals and final answers come from the durable timeline. Add the work between them without replaying controls or output. */
export function taskActivity(events: AgentEventEnvelope[]): TimelineEntry[] {
  return activityOf(events).rows;
}

/** The activity rows, each with the turn it belongs to, and the newest turn. */
function activityOf(events: AgentEventEnvelope[]): { rows: TimelineEntry[]; turnOf: Map<string, string | null>; lastTurn: string | null | undefined } {
  const times = new Map(events.map(event => [event.eventId, event.occurredAt]));
  const rows: TimelineEntry[] = [];
  const turnOf = new Map<string, string | null>();
  const turns = projectTranscript(events);
  for (const turn of turns) {
    for (const block of turn.blocks) {
      const at = times.get(block.id);
      if (!at) continue;
      const id = `activity:${block.id}`;
      turnOf.set(id, turn.turnId);
      if (block.kind === 'activity') {
        rows.push({ id, at, label: activitySummary(block.members), text: block.members.map(step).join('\n') });
      }
      else if (block.kind === 'text' && block.role !== 'reasoning' && block.text.trim()) {
        rows.push({ id, at, label: block.role === 'planText' ? 'Plan' : 'Agent update', text: block.text });
      }
      else if (block.kind === 'plan') {
        rows.push({ id, at, label: 'Plan', text: block.steps.map(item => `${item.state === 'COMPLETED' ? '✓' : '•'} ${item.text}`).join('\n') });
      }
    }
  }
  return { rows, turnOf, lastTurn: turns.at(-1)?.turnId };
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
  const { rows, turnOf, lastTurn } = useMemo(() => activityOf(events), [events]);
  return { rows, turnOf, lastTurn, error, loading, earlier: cursor === null || loading ? null : () => setPageRequest({ before: cursor }) };
}
