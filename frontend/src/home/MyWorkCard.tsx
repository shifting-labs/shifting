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
import { ChevronRight, ListTodo } from 'lucide-react';
import { Fragment } from 'react';
import type { AgendaTargetDto, PullRequestDto, WaitingDto } from '../types';
import { CardHead } from './HomeCard';
import { ItemKey, ItemState } from './ItemKey';
import { useCardAsk } from './askInCard';
import { nextStep, type OwnStep } from './ownSteps';
import { pickKey } from './today';
import { WORK_LANES, workPrStatus, type WorkItem } from './work';

const ORDER = ['progress', 'review', 'needs', 'ready'] as const;

/**
 * The card's line: what its next steps ask, merges as ready and the rest as needing the user, so it says what the list shows; with no
 * step, where the rest of the work stands.
 */
export function workSentence(steps: readonly WaitingDto[], counts: Record<(typeof ORDER)[number], number>): string {
  const ready = steps.filter(entry => entry.item.action === 'merge').length;
  const needs = steps.length - ready;
  const { review, progress } = counts;
  const readyText = `${ready} ${ready === 1 ? 'is' : 'are'} ready to merge`;
  if (needs > 0) return ready > 0 ? `${needs} need${needs === 1 ? 's' : ''} you, and ${readyText}.` : `${needs} need${needs === 1 ? 's' : ''} you.`;
  if (ready > 0) return `Nothing else needs you; ${readyText}.`;
  return review + progress === 0 ? 'Nothing of yours is open yet.' : `Nothing needs you: ${review} in review, ${progress} in progress.`;
}

export type StepPhase = 'idle' | 'held' | 'done';

/** How many items each stage lists; the rest are in the panel's My work. */
const PER_STAGE = 4;

/** One line of the card: an item, where it lives and its state, then its next step and the one thing to do now. */
type Row = { key: string; target: AgendaTargetDto; label: string; title: string; pull: Pick<PullRequestDto, 'state' | 'draft'> | null; next: string; entry: WaitingDto | null };

const same = (one: string | null, other: string | null) => one !== null && other !== null && one.toLowerCase() === other.toLowerCase();

/** Each stage's lines: its open work, a next step of the user's own pull request on the line of the work it belongs to, steps first. */
function stageRows(work: readonly WorkItem[], steps: readonly WaitingDto[], statusOf: (entry: WaitingDto) => string): Record<(typeof ORDER)[number], Row[]> {
  const rows: Record<(typeof ORDER)[number], Row[]> = { progress: [], review: [], needs: [], ready: [] };
  const used = new Set<WaitingDto>();
  for (const item of work.filter(each => each.ended === null)) {
    const entry = steps.find(step => item.prs.some(pr => same(pr.repo, step.item.target.repo) && pr.number === step.item.target.number)) ?? null;
    if (entry !== null) used.add(entry);
    const [pr] = item.prs;
    rows[item.lane].push({ key: item.key, label: item.label, title: item.title, entry,
      target: pr === undefined ? item.target : { kind: 'PULL', repo: pr.repo, number: pr.number, workspaceId: pr.workspaceId, accountId: pr.accountId, id: null, connectionId: null, cloudId: null },
      pull: pr === undefined ? null : { state: pr.state === 'draft' ? 'open' : pr.state, draft: pr.state === 'draft' },
      next: entry !== null ? statusOf(entry) : item.next ?? (pr === undefined ? '' : workPrStatus(pr).text) });
  }
  for (const entry of steps.filter(step => !used.has(step))) {
    rows[entry.item.action === 'merge' ? 'ready' : 'needs'].push({ key: `wait:${entry.item.ref}`, target: entry.item.target,
      label: pickKey(entry.item.target, 'global', entry.item.where), title: entry.item.title, pull: null, next: statusOf(entry), entry });
  }
  for (const lane of ORDER) rows[lane].sort((one, other) => Number(other.entry !== null) - Number(one.entry !== null));
  return rows;
}

/**
 * My work: how the user's work stands by stage, then each stage's work, a line each with its next step and the one thing to do now. A step
 * of their own pull request runs five seconds after its click, with Undo in its place until then. Show all my work lists everything.
 */
export default function MyWorkCard({ work, steps, phase, reload, onRun, onUndo, onOpen, onAll }: {
  work: WorkItem[];
  /** The user's own pull requests whose next step is theirs, oldest wait first, as Decide queues them. */
  steps: WaitingDto[];
  phase: (key: string) => StepPhase;
  reload: () => void;
  onRun: (entry: WaitingDto, step: OwnStep) => void;
  onUndo: (key: string) => void;
  onOpen: (target: AgendaTargetDto) => void;
  onAll: () => void;
}) {
  const ask = useCardAsk({ id: 'work', itemRef: 'work', visible: 'work', agents: [], about: { label: 'My work', tip: 'Everything you are working on' } });
  const counts = { progress: 0, review: 0, needs: 0, ready: 0 };
  for (const item of work) counts[item.lane]++;
  const statusOf = (entry: WaitingDto): string => {
    const { repo, number } = entry.item.target;
    const pr = work.flatMap(item => item.prs).find(each => each.repo.toLowerCase() === repo?.toLowerCase() && each.number === number);
    return pr === undefined ? entry.item.why : workPrStatus(pr).text;
  };
  const rows = stageRows(work, steps, statusOf);
  const line = (row: Row) => {
    const { entry } = row;
    const key = entry === null ? row.key : `wait:${entry.item.ref}`;
    const step = entry === null ? null : nextStep(entry, row.label, reload);
    const now = phase(key);
    return (
      <div key={row.key} role="listitem" className={`home-work__item${entry !== null ? ' home-work__step' : ''}`}>
        <span className="home-work__head">
          <ItemState target={row.target} pull={row.pull} withWord={false} />
          {row.label !== '' && <ItemKey target={row.target} text={row.label} />}
          <button type="button" className="home-work__title" title={`${row.title}${row.label === '' ? '' : ` · ${row.label}`}`} onClick={() => onOpen(row.target)}>{row.title}</button>
        </span>
        <span className="home-work__why">{now === 'held' && step !== null ? step.words.pending : row.next}</span>
        {step === null ? (
          <Button variant="ghost" size="sm" type="button" title={`Open ${row.label || row.title}`} onClick={() => onOpen(row.target)}>Open</Button>
        ) : entry !== null && (
          <Button variant="outline" size="sm" type="button" disabled={now === 'done'} title={now === 'held' ? 'Take it back before anything happens' : step.title}
            onClick={() => { if (now === 'held') onUndo(key); else onRun(entry, step); }}>
            {now === 'held' ? 'Undo' : now === 'done' ? step.words.done : step.label}
          </Button>
        )}
      </div>
    );
  };
  return (
    <article className={`home-work${ask.active ? ' is-asking' : ''}`} aria-label="My work">
      <CardHead kind={{ label: 'My work', icon: ListTodo }} meta={ask.back ?? (
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Everything you work on, finished work too" onClick={onAll}>Show all my work</Button>
      )} />
      <p className="home-work__line">{workSentence(steps, counts)}</p>
      {ask.active ? <div className="home-work__talk">{ask.thread}</div> : (
        <div className="home-work__body">
          <div className="home-work__stages" role="list" aria-label="Your work by stage">
            {ORDER.map((lane, index) => (
              <Fragment key={lane}>
                {index > 0 && <ChevronRight size={14} className="home-work__to" aria-hidden="true" />}
                <div role="listitem" className={`home-work__stage is-${lane}`} title={WORK_LANES.find(each => each.id === lane)?.hint}>
                  <span className="home-work__count">{counts[lane]}</span>
                  <span className="home-work__name">{WORK_LANES.find(each => each.id === lane)?.name}</span>
                </div>
              </Fragment>
            ))}
          </div>
          {ORDER.filter(lane => rows[lane].length > 0).map(lane => (
            <section key={lane} className="home-work__lane" aria-label={WORK_LANES.find(each => each.id === lane)?.name}>
              <h3 className="home-work__lane-name">{WORK_LANES.find(each => each.id === lane)?.name}</h3>
              <div role="list" className="home-work__items">{rows[lane].slice(0, PER_STAGE).map(line)}</div>
              {rows[lane].length > PER_STAGE && (
                <Button variant="ghost" size="sm" type="button" className="upfront-button home-work__more" onClick={onAll}>{rows[lane].length - PER_STAGE} more</Button>
              )}
            </section>
          ))}
        </div>
      )}
      {!ask.active && ask.line}
    </article>
  );
}
