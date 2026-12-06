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
import type { ProviderUsageWindowDto } from '../types';

export type Tone = '' | 'warn' | 'bad';

/** Where a limit is heading if use goes on at its average rate since its span began. */
export function forecast(window: ProviderUsageWindowDto, now: number, stale = false) {
  const start = window.startsAt === null ? NaN : Date.parse(window.startsAt);
  const reset = window.resetsAt === null ? NaN : Date.parse(window.resetsAt);
  const used = Math.max(0, window.usedPercent);
  const expired = Number.isFinite(reset) && reset <= now;
  const span = !expired && Number.isFinite(start) && Number.isFinite(reset) && start < now && now < reset ? { start, reset } : null;
  const rate = span === null ? null : used / (now - span.start);
  const outAt = used >= 100 ? now : rate !== null && rate > 0 ? now + (100 - used) / rate : null;
  const outBefore = span !== null && outAt !== null && outAt < span.reset;
  const end = span === null || rate === null || outBefore ? null : used + rate * (span.reset - now);
  const tone: Tone = used >= 100 ? 'bad' : outBefore && !stale ? 'warn' : '';
  const verdict = expired ? 'Waiting for reset' : used >= 100 ? 'Out now' : stale ? 'Update needed'
    : outBefore && outAt !== null ? `Out in ${duration(outAt - now)}` : end !== null ? `≈${Math.round(end)}% at reset` : '';
  return { span, used, outAt: outBefore ? outAt : null, end, tone, verdict };
}

/** A span of time as people say it: "1d 22h", "15h", "2h 24m" or "41m". */
export function duration(ms: number): string {
  const minutes = Math.max(1, Math.round(ms / 60_000));
  if (minutes >= 1440) return `${Math.floor(minutes / 1440)}d ${Math.round(minutes % 1440 / 60)}h`;
  if (minutes >= 600) return `${Math.round(minutes / 60)}h`;
  if (minutes >= 60) return `${Math.floor(minutes / 60)}h${minutes % 60 === 0 ? '' : ` ${minutes % 60}m`}`;
  return `${minutes}m`;
}

export function resetLabel(resetsAt: string | null, now: number): string {
  const reset = resetsAt === null ? NaN : Date.parse(resetsAt);
  if (!Number.isFinite(reset)) return 'Reset time unavailable';
  return reset <= now ? 'Reset · awaiting update' : `Resets in ${duration(reset - now)}`;
}
