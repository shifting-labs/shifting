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
import { useEffect, useState } from 'react';
import { BookOpen, Check, CircleCheck, ClipboardCheck, CloudOff, Copy, Eye, FileDiff, GitMerge, ListChecks, X, type LucideIcon } from 'lucide-react';
import { clock, plural } from '@bytequay/ui/displayText';
import Avatar from '../Avatar';
import { openArtifact } from '../artifacts/ArtifactsPage';
import { errorMessage } from '../errorMessage';
import { doneSummary, type DoneGroup } from '../home/done';
import { openTarget } from '../home/TodayList';
import type { AgendaTargetDto, DoneActivityDto, DoneItemDto } from '../types';
import { dayParts, isoDay, parseDay, shiftDay, splitRepo } from './model';

export type DoneSpan = 'today' | 'yesterday' | 'week';

const SPANS: { id: DoneSpan; label: string }[] = [
  { id: 'today', label: 'Today' },
  { id: 'yesterday', label: 'Yesterday' },
  { id: 'week', label: 'This week' },
];

/** A span's first and last day: today, yesterday, or this week from its Monday through today. */
export function spanDays(span: DoneSpan, today: string): { from: string; to: string } {
  if (span === 'today') return { from: today, to: today };
  if (span === 'yesterday') return { from: shiftDay(today, -1), to: shiftDay(today, -1) };
  return { from: shiftDay(today, -((parseDay(today).getDay() + 6) % 7)), to: today };
}

/** Each kind's icon, its colour, its group in the counts and the summary, and the verb its row leads with. */
const KINDS: Record<DoneItemDto['kind'], { icon: LucideIcon; tone: string; group: DoneGroup; verb: string }> = {
  MERGED: { icon: GitMerge, tone: 'purple', group: 'Merged', verb: '' },
  MERGED_BY_YOU: { icon: GitMerge, tone: 'purple', group: 'Reviewed', verb: 'Merged' },
  APPROVED: { icon: Check, tone: 'success', group: 'Reviewed', verb: 'Approved' },
  CHANGES_REQUESTED: { icon: FileDiff, tone: 'danger', group: 'Reviewed', verb: 'Requested changes on' },
  REVIEWED: { icon: Eye, tone: 'link', group: 'Reviewed', verb: 'Reviewed' },
  ISSUE_CLOSED: { icon: CircleCheck, tone: 'muted', group: 'Issues closed', verb: 'Closed' },
  TASK_DONE: { icon: ListChecks, tone: 'orange', group: 'Done', verb: 'Done' },
  WORK_DONE: { icon: ListChecks, tone: 'orange', group: 'Done', verb: 'Done' },
};

/** The counts by kind: an icon, the number and a word, the sentence on hover, and nothing for a zero. */
const COUNTS: { group: DoneGroup; icon: LucideIcon; tone: string; word: string; title: (count: number) => string }[] = [
  { group: 'Merged', icon: GitMerge, tone: 'purple', word: 'merged', title: count => `${plural(count, 'pull request')} merged` },
  { group: 'Reviewed', icon: Eye, tone: 'link', word: 'reviewed', title: count => `${plural(count, 'pull request')} reviewed` },
  { group: 'Issues closed', icon: CircleCheck, tone: 'muted', word: 'closed', title: count => `${plural(count, 'issue')} closed` },
  { group: 'Done', icon: ListChecks, tone: 'orange', word: 'done', title: count => `${plural(count, 'task')} done` },
];

/** Where a row opens: its pull request, issue, task or work item, as Today's rows open theirs. */
function doneTarget(item: DoneItemDto): AgendaTargetDto {
  const kind = item.kind === 'TASK_DONE' ? 'TASK' : item.kind === 'WORK_DONE' ? 'WORK' : item.kind === 'ISSUE_CLOSED' ? 'ISSUE' : 'PULL';
  return { kind, workspaceId: item.workspaceId, repo: item.repo, number: item.number, id: item.id, connectionId: null, cloudId: null };
}

/** The finished item a row names, as the backend's stories and gains name it: "owner/repo#12", or "task:{id}" and "work:{id}". */
export function doneSubject(item: DoneItemDto): string {
  return item.repo !== null && item.number !== null ? `${item.repo}#${item.number}` : `${item.kind === 'TASK_DONE' ? 'task' : 'work'}:${item.id ?? ''}`;
}

type Read = { key: string; activity: DoneActivityDto | null; error: string | null };

/**
 * What the user finished over a span, read while Done shows and narrowed by Recent's search and workspace; Copy summary puts the span
 * on the clipboard as stand-up notes, and the copied text shows under the head until closed or the span changes. Rows the user picks
 * become one story page in Artifacts, opened once it is written.
 */
export function useDone(active: boolean, query: string, workspace: string) {
  const [span, setSpanState] = useState<DoneSpan>('week');
  const [copied, setCopied] = useState(false);
  const [read, setRead] = useState<Read | null>(null);
  const [picked, setPicked] = useState<ReadonlySet<string>>(new Set());
  const [making, setMaking] = useState(false);
  const [storyError, setStoryError] = useState<string | null>(null);
  const today = isoDay(new Date());
  const { from, to } = spanDays(span, today);
  const key = `${from}:${to}`;
  useEffect(() => {
    if (!active) return;
    let live = true;
    void Promise.resolve().then(() => window.bridge.fetchDone(from, to)).then(
      activity => { if (live) setRead({ key, activity, error: null }); },
      (failure: unknown) => { if (live) setRead({ key, activity: null, error: errorMessage(failure) }); });
    return () => { live = false; };
  }, [active, from, to, key]);
  const shown = read?.key === key ? read : null;
  const text = query.toLowerCase();
  const items = (shown?.activity?.items ?? []).filter(item => (text === '' || item.title.toLowerCase().includes(text))
    && (workspace === '' || item.workspaceId === workspace));
  const summary = doneSummary(`${SPANS.find(each => each.id === span)?.label ?? 'Done'}:`, items);
  return {
    span, items, summary, today, copied,
    loading: shown === null,
    error: shown?.error ?? null,
    complete: shown?.activity?.complete !== false,
    setSpan: (next: DoneSpan) => { setSpanState(next); setCopied(false); setPicked(new Set()); },
    picked, making, storyError,
    pick: (subject: string) => setPicked(current => {
      const next = new Set(current);
      if (!next.delete(subject)) next.add(subject);
      return next;
    }),
    // The first picked row in the list leads the story and names it until the page does.
    makeStory: () => {
      setMaking(true);
      setStoryError(null);
      window.bridge.makeStory([...new Set(items.map(doneSubject))].filter(subject => picked.has(subject))).then(story => {
        setPicked(new Set());
        openArtifact(story.workspaceId, story.artifactId);
      }, (failure: unknown) => setStoryError(errorMessage(failure))).finally(() => setMaking(false));
    },
    copy: () => { void navigator.clipboard.writeText(summary); setCopied(true); },
    closeCopied: () => setCopied(false),
  };
}

export type Done = ReturnType<typeof useDone>;

/** Done's half of the filter row: the span, the counts by kind, and Copy summary at the end. */
export function DoneBar({ done }: { done: Done }) {
  const name = SPANS.find(each => each.id === done.span)?.label ?? '';
  return <>
    <span className="rc-seg" role="tablist" aria-label="Span">
      {SPANS.map(each => (
        <button key={each.id} type="button" role="tab" aria-selected={done.span === each.id} className="rc-seg__item"
          onClick={() => done.setSpan(each.id)}>{each.label}</button>
      ))}
    </span>
    <div className="rc-counts" role="list" aria-label="Counts by kind">
      {COUNTS.map(({ group, icon: Icon, tone, word, title }) => {
        const count = done.items.filter(item => KINDS[item.kind].group === group).length;
        return count === 0 ? null : (
          <span key={group} role="listitem" className="rc-counts__item" title={title(count)}>
            <Icon size={13} className={`is-${tone}`} aria-hidden="true" /><span className="rc-counts__n">{count}</span>{word}
          </span>
        );
      })}
      {!done.loading && !done.complete && (
        <span role="listitem" className="rc-counts__item" title="Some GitHub activity could not be read" aria-label="Some GitHub activity could not be read">
          <CloudOff size={13} aria-hidden="true" />
        </span>
      )}
    </div>
    <span className="rc-filters__spacer" />
    {done.picked.size > 0 && (
      <button type="button" className="rc-primary" disabled={done.making}
        title="Draft a story page in Artifacts from the picked work: its timeline, what you asked and decided, and what you learned"
        onClick={done.makeStory}>
        <BookOpen size={13} aria-hidden="true" />{done.making ? 'Writing the story…' : `Make a story (${done.picked.size})`}
      </button>
    )}
    <button type="button" className="rc-primary" disabled={done.items.length === 0} title={`Copy ${name.toLowerCase()} as stand-up notes with links`}
      onClick={done.copy}>
      {done.copied ? <Check size={13} aria-hidden="true" /> : <Copy size={13} aria-hidden="true" />}{done.copied ? 'Copied' : 'Copy summary'}
    </button>
  </>;
}

/** The copied notes, then what was finished under each day, newest first. */
export function DoneList({ done }: { done: Done }) {
  const days = [...new Set(done.items.map(item => isoDay(new Date(item.at))))];
  return <>
    {done.copied && (
      <div className="rc-copied" role="region" aria-label="Copied summary">
        <div className="rc-copied__head">
          <ClipboardCheck size={14} className="rc-copied__mark" aria-hidden="true" />
          <span className="rc-copied__title">On your clipboard</span>
          <span className="rc-copied__note">Markdown · paste into your stand-up</span>
          <button type="button" className="rc-copied__close" aria-label="Close" onClick={done.closeCopied}><X size={14} aria-hidden="true" /></button>
        </div>
        <pre className="rc-copied__text">{done.summary}</pre>
      </div>
    )}
    {done.storyError !== null && <div className="rc-empty" role="alert">{done.storyError}</div>}
    {done.loading
      ? <div className="rc-foot" role="status"><span className="rc-spin" aria-hidden="true" />Loading what you finished…</div>
      : done.error !== null
        ? <div className="rc-empty" role="alert">{done.error}</div>
        : days.length === 0
          ? <div className="rc-empty">Nothing finished in this span. A day off loses nothing.</div>
          : days.map(day => {
            const rows = done.items.filter(item => isoDay(new Date(item.at)) === day);
            const { label, date } = dayParts(day, done.today);
            return (
              <section key={day} className="rc-day" aria-label={label}>
                <div className="rc-day__head"><span className="rc-day__label">{label}</span><span className="rc-day__date">{date}</span><span className="rc-day__count">{rows.length}</span></div>
                <div className="rc-day__list" role="list">
                  {rows.map(item => <DoneRow key={`${item.kind}:${item.repo ?? ''}#${item.number ?? item.id ?? ''}:${item.at}`} item={item}
                    picked={done.picked.has(doneSubject(item))} onPick={() => done.pick(doneSubject(item))} />)}
                </div>
              </section>
            );
          })}
  </>;
}

function DoneRow({ item, picked, onPick }: { item: DoneItemDto; picked: boolean; onPick: () => void }) {
  const { icon: Icon, tone, verb } = KINDS[item.kind];
  const repo = splitRepo(item.repo);
  const key = repo === null || item.number === null ? null : `${repo.name}#${item.number}`;
  return (
    <div role="listitem" className="rc-row is-pickable" tabIndex={0} title={`${verb || 'Merged'} ${item.title}${item.repo === null ? '' : ` · ${item.repo}#${item.number}`}`}
      onClick={() => openTarget(doneTarget(item))}
      onKeyDown={event => {
        if (event.target !== event.currentTarget || (event.key !== 'Enter' && event.key !== ' ')) return;
        event.preventDefault();
        openTarget(doneTarget(item));
      }}>
      <input type="checkbox" className="rc-row__pick" checked={picked} aria-label={`Pick ${item.title} for a story`} title="Pick for a story"
        onClick={event => event.stopPropagation()} onChange={onPick} />
      <span className={`rc-row__icon is-${tone}`}><Icon size={16} aria-hidden="true" /></span>
      <span className="rc-row__main">
        <span className="rc-row__title">
          {verb !== '' && <span className="rc-row__verb">{verb}</span>}
          <span className="rc-row__text">{item.title}</span>
          {key !== null && <span className="rc-row__key">{key}</span>}
        </span>
        {item.author !== null && (
          <span className="rc-row__meta">
            <Avatar login={item.author} size={18} />
            <span className="rc-row__who">{item.author}</span>
            <span className="rc-row__sep">·</span>
            <span className="rc-row__where">{item.repo}</span>
          </span>
        )}
      </span>
      <span className="rc-row__tail"><time className="rc-row__time" dateTime={item.at} title={new Date(item.at).toLocaleString()}>{clock(item.at)}</time></span>
    </div>
  );
}
