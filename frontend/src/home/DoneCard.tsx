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
import { useEffect, useState } from 'react';
import { ArrowRight, Check, GitMerge, GitPullRequest, Lightbulb, Mountain, Pencil, Sprout, TriangleAlert, UserRoundCheck, Wrench, X } from 'lucide-react';
import { LevelRings } from '../assistant/Lately';
import { StoryButton } from '../artifacts/StoryButton';
import Avatar from '../Avatar';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import type { AgendaItemDto, FinishDto, LatelyAreaDto, LessonDraftDto, StoryLinkDto } from '../types';
import { areaFolder, shortKey } from './today';

/** A finish this recent shows as a card; later it is a line where it stood. */
export const FRESH_MS = 60 * 60 * 1000;
/** A lesson is one sentence; the backend keeps at most this many characters. */
const MAX_LESSON = 140;
/** A run of finishes ends after this pause. */
const PAUSE_MS = 30 * 60 * 1000;
/** The area bar's full width, in effort. */
const SCALE = 60;

export const LEVEL_NAMES: Record<LatelyAreaDto['level'], string> = {
  new: 'New', contributor: 'Contributor', regular: 'Regular', go_to: 'Go-to',
};

/** One tick per effort point, so length is the value; only finished work has effort. */
export function EffortTicks({ effort, title }: { effort: number; title: string }) {
  return (
    <span className="effort-ticks" title={title}>
      {Array.from({ length: effort }, (_, index) => <span key={index} style={{ animationDelay: `${index * 20}ms` }} />)}
    </span>
  );
}

/** A change's size by its lines, S to XL. */
const sizeOf = (lines: number) => lines < 50 ? 'S' : lines < 300 ? 'M' : lines < 1000 ? 'L' : 'XL';

export function effortTip(finish: Pick<FinishDto, 'kind' | 'effort' | 'lines' | 'rounds' | 'repairs' | 'daysOpen'>): string {
  const size = sizeOf(finish.lines);
  const repairs = finish.repairs === 0 ? '' : ` · ${finish.repairs} failed ${finish.repairs === 1 ? 'check' : 'checks'} fixed`;
  return finish.kind === 'review'
    ? `Effort ${finish.effort} of 14 · size ${size}, ${finish.lines} lines · ${finish.rounds} ${finish.rounds === 1 ? 'commit' : 'commits'} you reviewed`
    : `Effort ${finish.effort} of 14 · size ${size}, ${finish.lines} lines · ${finish.rounds} review ${finish.rounds === 1 ? 'round' : 'rounds'} after the first · ${finish.daysOpen} days open${repairs}`;
}

const day = (value: string) => new Date(value).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });

/** A finish of effort 4 or more from the last hour is a card; anything else done is a line. */
export function showsAsCard(item: AgendaItemDto, now: number): boolean {
  return item.status === 'done' && (item.finish?.effort ?? 0) >= 4 && item.doneAt !== null && now - Date.parse(item.doneAt) < FRESH_MS;
}

/** The change a pick is about as the ledger names it, such as owner/repo#12. */
export function subjectOf(item: AgendaItemDto): string {
  return `${item.target.repo ?? ''}#${item.target.number ?? 0}`;
}

/**
 * A finish worth a moment: what kind of work it was and its effort, then whom it unblocked and how much its area grew, and for a large
 * change the story of how it got there.
 */
export function DoneCard({ item, finish, keyText, lesson, story, onLesson }: {
  item: AgendaItemDto;
  finish: FinishDto;
  keyText: string;
  /** The day's drafted lesson, when it is for this change. */
  lesson?: LessonDraftDto;
  /** The story this change is told in, once one is drafted. */
  story?: StoryLinkDto;
  onLesson: () => void;
}) {
  const size = sizeOf(finish.lines);
  const source = finish.kind === 'shipped' ? `Shipped · ${keyText} · ${size} · ${finish.lines} lines` : `Review merged · ${keyText}`;
  const short = shortKey(keyText);
  return (
    <div className="assistant-card is-done">
      <span className="done-tile" title="Finished"><GitMerge size={15} aria-hidden="true" /></span>
      <div className="assistant-card__main">
        <div className="assistant-card__verdict pick-title" title={item.title}>{item.title}</div>
        <div className="assistant-card__source" title={source}>{source}</div>
      </div>
      <span className="done-effort" title={effortTip(finish)}><EffortTicks effort={finish.effort} title={effortTip(finish)} />{finish.effort}</span>
      <div className="assistant-card__body done-body">
        {finish.story.length > 0 && <Story story={finish.story} />}
        {story !== undefined && <StoryButton story={story} />}
        <div className="done-gains">
          {finish.unblocked !== null && (
            <div className="done-gain" title={`Unblocked ${finish.unblocked}: ${short} merged after your review.`}>
              <UserRoundCheck size={14} className="done-gain__icon is-unblocked" aria-hidden="true" />
              <span className="done-person"><Avatar login={finish.unblocked} size={18} />{finish.unblocked}<span className="done-person__key">{short}</span></span>
            </div>
          )}
          {finish.area !== null && <AreaGrowth area={finish.area} />}
          {lesson !== undefined && <LessonRow lesson={lesson} onChanged={onLesson} />}
        </div>
      </div>
    </div>
  );
}

/**
 * The day's drafted lesson as a gain row: Keep it for the user's agents, Edit it in place first, or Discard it. Kept, it stays as the
 * row "Lesson kept from #12"; discarded, nothing is left.
 */
export function LessonRow({ lesson, onChanged }: { lesson: LessonDraftDto; onChanged: () => void }) {
  const [shown, setShown] = useState(lesson);
  const [editing, setEditing] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => setShown(lesson), [lesson]);
  const key = shortKey(shown.subject);
  const send = (keep: boolean, text: string | null) => {
    setBusy(true);
    setError(null);
    void window.bridge.keepLesson(keep, text)
      .then(next => {
        setShown(next);
        setEditing(null);
        onChanged();
      })
      .catch((cause: unknown) => setError(errorMessage(cause)))
      .finally(() => setBusy(false));
  };
  if (shown.state === 'discarded') return null;
  if (shown.state === 'kept') {
    return (
      <div className="done-gain" title={shown.text}>
        <Lightbulb size={14} className="done-gain__icon is-learned" aria-hidden="true" />
        <span className="done-lesson__kept">Lesson kept from {key}</span>
      </div>
    );
  }
  return (
    <div className="done-gain done-lesson">
      <span title={`A lesson drafted from ${key} for your agents; nothing is kept unless you keep it`}>
        <Lightbulb size={14} className="done-gain__icon is-learned" aria-hidden="true" />
      </span>
      <div className="done-lesson__main">
        {editing === null
          ? <span className="done-lesson__text">{shown.text}</span>
          : (
            <textarea className="done-lesson__input" rows={1} maxLength={MAX_LESSON} value={editing} aria-label="Lesson" autoFocus
              onChange={event => setEditing(event.target.value)}
              onKeyDown={event => {
                if (event.key === 'Escape') {
                  event.preventDefault();
                  event.stopPropagation();
                  setEditing(null);
                }
                else if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                  event.preventDefault();
                  if (editing.trim() !== '') send(true, editing);
                }
              }} />
          )}
        <div className="done-lesson__actions">
          {editing === null
            ? <>
              <Button size="sm" type="button" className="assistant-button is-primary" disabled={busy} title={`Keep this lesson for your agents in ${key}'s area`}
                onClick={() => send(true, shown.text)}>
                <Check size={13} aria-hidden="true" />Keep
              </Button>
              <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} title="Change the words, then keep it" onClick={() => setEditing(shown.text)}>
                <Pencil size={13} aria-hidden="true" />Edit
              </Button>
              <span className="assistant-spacer" />
              <IconButton label="Discard" title="Discard this draft; nothing is kept" disabled={busy} onClick={() => send(false, null)}>
                <X size={14} aria-hidden="true" />
              </IconButton>
            </>
            : <>
              <Button size="sm" type="button" className="assistant-button is-primary" disabled={busy || editing.trim() === ''} title="Keep the lesson in these words"
                onClick={() => send(true, editing)}>
                <Check size={13} aria-hidden="true" />Save
              </Button>
              <Button variant="outline" size="sm" type="button" className="assistant-button" disabled={busy} title="Back to the draft (Esc)" onClick={() => setEditing(null)}>Cancel</Button>
            </>}
        </div>
        {error !== null && <div className="pick-refusal" role="alert"><TriangleAlert size={12} aria-hidden="true" /><span>{error}</span></div>}
      </div>
    </div>
  );
}

function AreaGrowth({ area }: { area: NonNullable<FinishDto['area']> }) {
  return (
    <div className="done-gain" title={areaGrowthTip(area)}>
      <Sprout size={14} className="done-gain__icon is-grown" aria-hidden="true" />
      <AreaBar area={area} />
    </div>
  );
}

export function areaGrowthTip(area: NonNullable<FinishDto['area']>): string {
  return `${areaFolder(area.key)} grew by ${area.added} effort, to ${area.before + area.added} all time${area.levelChanged ? `. Its level is now ${LEVEL_NAMES[area.level]}.` : '.'}`;
}

/** An area's level, its effort before (light) and what was added (bright), and a new level's name. */
export function AreaBar({ area }: { area: NonNullable<FinishDto['area']> }) {
  const width = (effort: number) => `${Math.min(100, effort / SCALE * 100)}%`;
  return (
    <span className="done-area">
      <LevelRings level={area.level} />
      <span className="done-area__path">{areaFolder(area.key)}</span>
      <span className="done-area__bar" aria-hidden="true">
        <span className="is-before" style={{ width: width(area.before) }} /><span className="is-added" style={{ width: width(area.added) }} />
      </span>
      <span className="done-area__plus">+{area.added}</span>
      {area.levelChanged && <span className="done-area__level">{LEVEL_NAMES[area.level]}</span>}
    </span>
  );
}

/** A large change's life in order; equal spacing, since the order is known and the gaps are not drawn as time. */
function Story({ story }: { story: FinishDto['story'] }) {
  const first = story[0];
  const last = story[story.length - 1];
  const days = Math.round((Date.parse(last.at) - Date.parse(first.at)) / 86_400_000);
  const rounds = story.filter(step => step.kind === 'round').length;
  const fixed = story.filter(step => step.kind === 'fixed').length;
  const checks = fixed === 0 ? '' : `, ${fixed} failed ${fixed === 1 ? 'check' : 'checks'} fixed`;
  return (
    <div className="done-story" role="img" aria-label={`Opened ${day(first.at)}, ${rounds} review ${rounds === 1 ? 'round' : 'rounds'}${checks}, merged ${day(last.at)}`}>
      <div className="done-story__dates"><span>{day(first.at)}</span><span className="done-story__span">{days} {days === 1 ? 'day' : 'days'}</span><span>{day(last.at)}</span></div>
      <div className="done-story__line">
        {story.map((step, index) => (
          <span key={index} className={`done-story__node is-${step.kind}`}
            title={step.kind === 'opened' ? `Opened ${day(step.at)}` : step.kind === 'merged' ? `Merged ${day(step.at)}`
              : step.kind === 'fixed' ? `Failed checks fixed, ${day(step.at)}` : `Review round ${step.round}, ${day(step.at)}`}>
            {step.kind === 'opened' ? <GitPullRequest size={12} aria-hidden="true" /> : step.kind === 'merged' ? <GitMerge size={12} aria-hidden="true" />
              : step.kind === 'fixed' ? <Wrench size={12} aria-hidden="true" /> : step.round}
          </span>
        ))}
      </div>
    </div>
  );
}

/** A run of three finishes or more that ended with a 30-minute pause: the run's finishes, its main area and its hardest item. */
export function stretchOf(items: AgendaItemDto[], now: number): { run: AgendaItemDto[]; area: string | null; hardest: AgendaItemDto } | null {
  const finished = items.filter(item => item.status === 'done' && item.doneAt !== null && item.finish !== null)
    .sort((left, right) => Date.parse(left.doneAt ?? '') - Date.parse(right.doneAt ?? ''));
  if (finished.length < 3 || now - Date.parse(finished[finished.length - 1].doneAt ?? '') < PAUSE_MS) return null;
  let start = finished.length - 1;
  while (start > 0 && Date.parse(finished[start].doneAt ?? '') - Date.parse(finished[start - 1].doneAt ?? '') < PAUSE_MS) start--;
  const run = finished.slice(start);
  if (run.length < 3) return null;
  const byArea = new Map<string, number>();
  run.forEach(item => { if (item.area !== null) byArea.set(item.area, (byArea.get(item.area) ?? 0) + (item.finish?.effort ?? 0)); });
  const area = [...byArea.entries()].sort((left, right) => right[1] - left[1])[0]?.[0] ?? null;
  const hardest = [...run].sort((left, right) => (right.finish?.effort ?? 0) - (left.finish?.effort ?? 0))[0];
  return { run, area, hardest };
}

/** The stretch marker: one column per finish by its effort, the count, the main area and the hardest, then the next pick. */
export function StretchMarker({ stretch, next, keyOf, onNext }: {
  stretch: NonNullable<ReturnType<typeof stretchOf>>;
  next: AgendaItemDto | undefined;
  keyOf: (item: AgendaItemDto) => string;
  onNext: () => void;
}) {
  const folder = stretch.area === null ? null : areaFolder(stretch.area);
  const hardest = keyOf(stretch.hardest);
  return (
    <div className="stretch" title={`${stretch.run.length} finished in a row before a 30-minute pause${folder === null ? '' : `, mostly in ${folder}`}; the hardest was ${hardest} (effort ${stretch.hardest.finish?.effort ?? 0}).`}>
      <span className="stretch__bars" aria-hidden="true">
        {stretch.run.map(item => <span key={item.ref} style={{ height: Math.max(3, item.finish?.effort ?? 0) }} />)}
      </span>
      <span className="stretch__count">{stretch.run.length} done</span>
      {folder !== null && <><span className="stretch__dot" aria-hidden="true" /><span className="stretch__area">{folder}</span></>}
      <span className="stretch__dot" aria-hidden="true" />
      <span className="stretch__hardest" title="Hardest in the run"><Mountain size={13} aria-hidden="true" />{hardest}</span>
      <span className="assistant-spacer" />
      {next !== undefined && (
        <button type="button" className="stretch__next" title={`Next pick: ${next.title}`} onClick={onNext}>
          Next {keyOf(next)}<ArrowRight size={12} aria-hidden="true" />
        </button>
      )}
    </div>
  );
}

