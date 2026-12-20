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
import { ArrowDown, ArrowUp, LoaderCircle } from 'lucide-react';
import { useCallback, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { useNow } from '../useNow';
import { tokenCount } from '../usage/TokenCharts';
import type { AgentEventEnvelope } from './events';
import { formatDuration } from './transcript';

export type RunUsage = { inputTokens: number; cachedInputTokens: number; outputTokens: number };

/** What a turn has used so far: the agent's own running total, which its subagents' events do not carry. */
export function runUsage(events: AgentEventEnvelope[], turnId: string | null): RunUsage | null {
  const latest = events.findLast(event => event.type === 'usage' && event.turnId === turnId && event.source.parentProviderThreadId === null);
  return latest?.type === 'usage' ? latest.payload : null;
}

/** How long a run has taken and the tokens it has used, by the message box only while it runs. Pressed, it says the rest. */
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
