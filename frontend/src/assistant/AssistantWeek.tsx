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
import { useCallback, useEffect, useState } from 'react';
import { ArrowUpRight, ChevronDown, ChevronUp, Sparkles } from 'lucide-react';
import { WrongDecision } from '../agents/AgentConversation';
import { RuleSource, type RuleHistory } from '../cards/RuleSource';
import { pollVisible } from '../ide/pollVisible';
import { settingsRoute } from '../settings/routes';
import type { AssistantFinishedDto } from '../types';
import { useNow } from '../useNow';
import '../css/upfront.css';

const WHY: Record<AssistantFinishedDto['level'], string> = {
  Act: 'You activated it, so it acts without asking', Suggest: 'It prepares the work for you to check', Watch: 'It only records what it would have done',
};

/** What a row of the Assistant's own work says when its rule's name opens. */
export function finishedHistory(row: AssistantFinishedDto): RuleHistory {
  const answer = row.decided ? row.wrong ? 'You marked it wrong' : 'Not marked wrong' : row.answer;
  return { rule: row.rule, level: row.level, steps: [
    { label: 'What happened', text: row.key === null ? row.what : `${row.what} · ${row.key}` },
    { label: 'Why', text: row.because ?? WHY[row.level] },
    { label: 'What it did', text: row.did },
    ...answer === null ? [] : [{ label: 'Your answer' as const, text: answer }],
  ] };
}

const since = (at: number, now: number): string => now - at < 60_000 ? 'now' : now - at < 3_600_000 ? `${Math.floor((now - at) / 60_000)}m`
  : now - at < 86_400_000 ? `${Math.floor((now - at) / 3_600_000)}h` : `${Math.floor((now - at) / 86_400_000)}d`;

/** What the Assistant did, a row each: what, about what, its rule and when; a row opens to why, and Decide for me's answer offers Wrong. */
export function AssistantRows({ rows, label, now }: { rows: AssistantFinishedDto[]; label: string; now: number }) {
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set());
  const flip = (key: string) => setOpen(current => {
    const next = new Set(current);
    if (!next.delete(key)) next.add(key);
    return next;
  });
  return (
    <div className="upfront-list" role="list" aria-label={label}>
      {rows.map(row => (
        <div key={row.id} role="listitem" className="upfront-list__item">
          <div className="upfront-list__row" onClick={() => flip(row.id)} aria-expanded={open.has(row.id)}
            title={`${row.did} · ${row.what}${row.key === null ? '' : ` · ${row.key}`}`}>
            <Sparkles size={14} className={row.wrong ? 'is-danger' : row.kind === 'WATCHED' ? 'is-muted' : 'is-link'} aria-hidden="true" />
            {/* Two lines, so what it did and on what stay readable in the narrow panel: then where, and the rule's name. */}
            <span className="upfront-list__text is-two-line">
              <span className="upfront-list__line"><span className="upfront-list__out">{row.did}</span><span className="upfront-list__what">{row.what}</span></span>
              <span className="upfront-list__sub">{row.key !== null && <span className="upfront-list__key">{row.key}</span>}<RuleSource history={finishedHistory(row)} /></span>
            </span>
            <span className="upfront-list__when">{since(Date.parse(row.at), now)}</span>
            {open.has(row.id) ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
          </div>
          {open.has(row.id) && <>
            <div className="upfront-detail">
              <span className="upfront-detail__question">{row.because ?? row.answer ?? row.did}</span>
              <span className="upfront-detail__by">{`${row.rule} · ${row.level}`}</span>
            </div>
            {row.decided && <div className="upfront-detail__wrong">{row.wrong ? <span>Marked wrong</span> : <WrongDecision target={{ approvalId: row.id }} />}</div>}
          </>}
        </div>
      ))}
    </div>
  );
}

/** The week's groups, each counting exactly the rows it opens. */
const GROUPS: { kind: AssistantFinishedDto['kind']; label: string; tip: string }[] = [
  { kind: 'DONE', label: 'Done for you', tip: 'Answers Decide for me gave, and what rules you activated did' },
  { kind: 'PREPARED', label: 'Prepared', tip: 'Work a rule got ready for you to check' },
  { kind: 'SUGGESTED', label: 'Suggested', tip: 'Picks it showed on cards you answered' },
  { kind: 'WATCHED', label: 'Would have', tip: 'What it would have done where it only watches, to judge before you move it up' },
];

/**
 * The Assistant's week: what it did for the user, what it prepared and suggested, and what it would have done where it only watches; each
 * count opens the rows it counts, and a group with none is left out. What it may do is the rules' own page.
 */
export function AssistantWeek() {
  const [rows, setRows] = useState<AssistantFinishedDto[] | null>(null);
  const [open, setOpen] = useState<AssistantFinishedDto['kind'] | null>(null);
  const now = useNow(true);
  const load = useCallback(async () => {
    const read = window.bridge.assistantFinished;
    if (read === undefined) { setRows([]); return; }
    try { setRows(await read(7)); }
    catch { setRows(current => current ?? []); }
  }, []);
  useEffect(() => pollVisible(load, 60_000), [load]);
  if (rows === null) return <div className="dock-empty">Reading the week…</div>;
  const groups = GROUPS.map(group => ({ ...group, rows: rows.filter(row => row.kind === group.kind) })).filter(group => group.rows.length > 0);
  const wrong = rows.filter(row => row.wrong).length;
  return (
    <div className="assistant-week" aria-label="The Assistant this week">
      {groups.length === 0 && <div className="dock-empty">Nothing yet this week. Rules start by watching; what they would have done shows here.</div>}
      {groups.map(group => (
        <div key={group.kind} className="assistant-week__group">
          <button type="button" className="upfront-group assistant-week__count" aria-expanded={open === group.kind} title={group.tip}
            onClick={() => setOpen(open === group.kind ? null : group.kind)}>
            <span className="upfront-group__label">{group.label}</span><span className="upfront-group__count">{group.rows.length}</span>
            {group.kind === 'DONE' && wrong > 0 && <span className="assistant-week__wrong" title={`You marked ${wrong} wrong`}>✗ {wrong}</span>}
            {open === group.kind ? <ChevronUp size={13} aria-hidden="true" /> : <ChevronDown size={13} aria-hidden="true" />}
          </button>
          {open === group.kind && <AssistantRows rows={group.rows} label={group.label} now={now} />}
        </div>
      ))}
      <a className="assistant-week__rules" href={settingsRoute('rules')}>What it may do for you<ArrowUpRight size={13} aria-hidden="true" /></a>
    </div>
  );
}
