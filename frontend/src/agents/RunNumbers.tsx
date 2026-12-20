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
import { ArrowDown, ArrowUp, CircleQuestionMark, LoaderCircle } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { pollVisible } from '../ide/pollVisible';
import { useNow } from '../useNow';
import { tokenCount } from '../usage/TokenCharts';
import type { AgentEventEnvelope } from './events';
import { formatDuration } from './transcript';

export type RunUsage = { inputTokens: number; cachedInputTokens: number; outputTokens: number };

const USAGE_POLL_MS = 2_000;

/** What a turn has used so far: the agent's own running total, which its subagents' events do not carry. */
export function runUsage(events: AgentEventEnvelope[], turnId: string | null): RunUsage | null {
  const latest = events.findLast(event => event.type === 'usage' && event.turnId === turnId && event.source.parentProviderThreadId === null);
  return latest?.type === 'usage' ? latest.payload : null;
}

/** What another page's running task has used so far, read again while the page is visible. Null reads nothing. */
export function useRunUsage(taskId: string | null): RunUsage | null {
  const [read, setRead] = useState<{ taskId: string; usage: RunUsage | null } | null>(null);
  useEffect(() => taskId === null ? undefined : pollVisible(async () => {
    // A failed read keeps the last numbers; the next one tries again.
    try {
      const { events } = await window.bridge.readAgentHistory(taskId);
      setRead({ taskId, usage: runUsage(events, events.findLast(event => event.turnId !== null)?.turnId ?? null) });
    }
    catch { /* kept */ }
  }, USAGE_POLL_MS), [taskId]);
  return read?.taskId === taskId ? read.usage : null;
}

/** How long a run has taken and the tokens it has used, in the header only while it runs. Pressed, it says the rest. */
export default function RunNumbers({ startedAt, usage, model }: { startedAt: string | null; usage: RunUsage | null; model?: string | null }): React.JSX.Element {
  const [open, setOpen] = useState(false);
  const now = useNow(true);
  const close = useCallback(() => setOpen(false), []);
  const popover = usePopoverDismiss<HTMLDivElement>(close, true, open);
  const rows: [string, string][] = [
    ...usage === null ? [] : [['Input', tokenCount(usage.inputTokens)], ['From cache', tokenCount(usage.cachedInputTokens)], ['Output', tokenCount(usage.outputTokens)]] satisfies [string, string][],
    ...model == null ? [] : [['Model', model]] satisfies [string, string][],
  ];
  return <span className="work-live-host">
    <button type="button" className="work-live" aria-label="This run" aria-haspopup="dialog" aria-expanded={open} disabled={rows.length === 0} onClick={() => setOpen(value => !value)}>
      <span><LoaderCircle className="work-live__spin" aria-hidden="true" />{startedAt === null ? 'Working' : formatDuration(now - Date.parse(startedAt))}</span>
      {usage !== null && <>
        <span title="Tokens in"><ArrowUp aria-hidden="true" />{tokenCount(usage.inputTokens)}</span>
        <span title="Tokens out"><ArrowDown aria-hidden="true" />{tokenCount(usage.outputTokens)}</span>
      </>}
    </button>
    {open && rows.length > 0 && <div ref={popover} className="work-live-pop" role="dialog" aria-label="This run">
      <dl>{rows.map(([name, value]) => <div key={name}><dt>{name}</dt><dd>{value}</dd></div>)}</dl>
    </div>}
  </span>;
}

/** In the run's place while its agent waits: the task holds the question. */
export function NeedsDecision({ onOpen }: { onOpen: () => void }): React.JSX.Element {
  return <button type="button" className="work-live is-waiting" onClick={onOpen}><CircleQuestionMark aria-hidden="true" />Needs your decision</button>;
}
