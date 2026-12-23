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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { AgendaCalendarDto, AgendaDto, AgendaItemDto, AgendaTargetDto, FinishDto } from '../types';
import { AgentHomeView } from '../agents/AgentHome';
import { stretchOf } from './DoneCard';
import { lastSaid } from './PullFolds';
import { ownNames, sortFiles } from './pullFiles';
import { pullEvents } from './pullTimeline';
import { pr, timelineActivity } from '../pulls/fixtures/pullRequest';
import TodayList from './TodayList';
import { areaFolder, areaNames, attentionKey, calendarFact, doneText, freeText, pickKey, showsToday, todayKeys, waitedText, whereText, withoutSnoozed } from './today';
import type { Handled } from './attention';
import type { TodayAgenda } from './useTodayAgenda';

const pull = (repo: string, number: number): AgendaTargetDto =>
  ({ kind: 'PULL', workspaceId: 'ws1', repo, number, id: String(number + 900_000), connectionId: null, cloudId: null });

function item(ref: string, status: AgendaItemDto['status'], extra: Partial<AgendaItemDto> = {}): AgendaItemDto {
  return {
    ref, reason: 'asked', action: 'review', title: `Review ${ref}`, why: 'riley asked for your review', at: '2026-10-13T08:00:00Z', workspaceId: 'ws1',
    target: pull('owner/repository', 31377), where: null, area: 'owner/repository:plugin/storage', size: 'M', upNextOf: null, explore: null, status, byYou: false,
    doneText: null, doneAt: null, finish: null, ...extra,
  };
}

function agenda(extra: Partial<AgendaDto> = {}): AgendaDto {
  return { day: '2026-10-16', generatedAt: '2026-10-16T09:02:00Z', items: [], calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {}, ...extra };
}

function render(value: AgendaDto, scope: 'global' | 'workspace' = 'global', error: string | null = null): string {
  const today: TodayAgenda = { agenda: value, error, mark: () => {}, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {} };
  return renderToStaticMarkup(<TodayList today={today} scope={scope} />);
}

describe('the Today model', () => {
  const items = [item('a', 'done', { doneText: 'Merged', doneAt: '2026-10-16T00:14:00Z' }), item('b', 'open'), item('c', 'tomorrow'), item('d', 'open')];

  it('names where an item lives, dropping the repository on its own workspace Home', () => {
    expect(whereText(pull('owner/repository', 31402), 'global')).toBe('owner/repository #31402');
    expect(whereText(pull('owner/repository', 31402), 'workspace')).toBe('#31402');
    expect(whereText({ ...pull('x/y', 1), kind: 'WORK', id: 'w1' }, 'global')).toBe('Work item');
    expect(whereText({ ...pull('x/y', 1), kind: 'WORK', id: 'w1' }, 'global', 'Snapshot metadata · 3/6')).toBe('Snapshot metadata · 3/6');
    expect(pickKey(pull('owner/repository', 31402), 'global')).toBe('owner/repository#31402');
    expect(pickKey(pull('owner/repository', 31402), 'workspace')).toBe('#31402');
  });

  it('reads an area key and how long someone has waited', () => {
    expect(areaFolder('owner/repository:plugin/storage')).toBe('plugin/storage');
    expect(areaFolder('owner/gateway')).toBe('gateway');
    // Shown together, two areas with one folder, such as a fork's and its upstream's, name their repositories.
    const named = areaNames(['upstream/engine:plugin/delta', 'me/engine_fork:plugin/delta', 'upstream/engine:core/main', 'a/tools', 'b/tools']);
    expect(['upstream/engine:plugin/delta', 'me/engine_fork:plugin/delta', 'upstream/engine:core/main', 'a/tools'].map(named))
      .toEqual(['engine:plugin/delta', 'engine_fork:plugin/delta', 'core/main', 'a/tools']);
    const now = Date.parse('2026-10-16T12:00:00Z');
    expect(waitedText('2026-10-16T11:30:00Z', now)).toBeNull();
    expect(waitedText('2026-10-16T07:00:00Z', now)).toBe('5h');
    expect(waitedText('2026-10-14T07:00:00Z', now)).toBe('2d');
  });

  it('matches today items to Needs attention rows by their keys', () => {
    expect(attentionKey(pull('Owner/Repository', 7))).toBe('pr:900007');
    expect(attentionKey({ ...pull('Owner/Repository', 7), kind: 'ISSUE', workspaceId: 'ws' })).toBe('issue:ws:owner/repository#7');
    expect(attentionKey({ ...pull('x/y', 1), kind: 'TASK', id: 't1' })).toBe('task:t1');
    expect(attentionKey({ ...pull('x/y', 1), kind: 'JIRA', id: '10042', cloudId: 'cloud' })).toBe('jira:cloud:10042');
    expect(attentionKey({ ...pull('x/y', 1), kind: 'WORK', id: 'w1' })).toBeNull();
    expect([...todayKeys(agenda({ items }))]).toEqual(['pr:931377']);
  });

  it('leaves a snoozed item off Today until its snooze ends', () => {
    const value = agenda({ items: [item('a', 'open'), item('b', 'open', { target: pull('owner/repository', 31402) })] });
    const snoozed: Handled = { 'pr:931402': { kind: 'snooze', until: 2_000, seenUpdatedAt: '', label: '1 hour' } };
    expect(withoutSnoozed(value, snoozed, 1_000).items.map(row => row.ref)).toEqual(['a']);
    expect(withoutSnoozed(value, snoozed, 2_000).items.map(row => row.ref)).toEqual(['a', 'b']);
    const acknowledged: Handled = { 'pr:931402': { kind: 'ack', until: null, seenUpdatedAt: '', label: 'acknowledged' } };
    expect(withoutSnoozed(value, acknowledged, 1_000)).toBe(value);
  });

  it('says what closed a done pick and when', () => {
    expect(doneText(item('a', 'done', { doneText: 'Checks passed' }))).toBe('Checks passed');
    expect(doneText(item('a', 'done', { doneText: 'Merged', doneAt: '2026-10-16T00:14:00Z' }))).toMatch(/^Merged \d{1,2}:\d{2}$/);
    expect(doneText(item('a', 'done', { byYou: true }))).toBe('Done');
  });

  it('always shows on Home, and on a workspace Home only with picks of its own', () => {
    expect(showsToday(null, 'global')).toBe(false);
    expect(showsToday(agenda(), 'global')).toBe(true);
    expect(showsToday(agenda(), 'workspace')).toBe(false);
    expect(showsToday(agenda({ items }), 'workspace')).toBe(true);
  });

  it('shows booked hours with the free time on hover, a dimmed clock when unread, and nothing when off', () => {
    const used: AgendaCalendarDto = { state: 'used', busyHours: 5.5, allDay: false, busy: [], free: [{ from: '12:30', to: '15:00' }] };
    expect(calendarFact(used)).toEqual({ text: '5.5 h', title: 'Free 12:30–15:00', dim: false });
    expect(calendarFact({ ...used, free: [], allDay: true })?.title).toBe('All-day event today · No free time between 9:00 and 18:00');
    expect(calendarFact({ ...used, state: 'unavailable' })).toEqual({ text: '', title: 'Calendar not checked', dim: true });
    expect(calendarFact({ ...used, state: 'off' })).toBeNull();
    expect(calendarFact(null)).toBeNull();
  });
});

describe('the Today section', () => {
  it('draws the open pick as a card with its kind, why line and a footer of steps', () => {
    const html = render(agenda({ items: [item('pr:owner/repository#31377', 'open', { action: 're_review', why: 'riley pushed 3 commits since your review' })] }));
    expect(html).toContain('<span class="assistant-state is-success">Re-review</span>');
    expect(html).not.toContain('pick-tile');
    // The title and the number open the pick, as its button does.
    expect(html).toContain('class="pick-open" title="Review pr:owner/repository#31377"');
    // The repository's avatar stands for the owner.
    expect(html).toMatch(/class="pick-number"[^>]*><span class="repo-avatar"[^>]*aria-label="owner\/repository"[^>]*>O<\/span>repository#31377<\/button>/);
    expect(html).toContain('aria-label="Fold"');
    expect(html).toContain('riley pushed 3 commits since your review');
    expect(html).toContain('Re-review</button>');
    expect(html).toContain('Tomorrow</button>');
    expect(html).toContain('Got it</button>');
    expect(html).toContain('aria-label="Less like this"');
    // No side line marks the reason, and nothing inside a card is bold.
    expect(html).not.toContain('__strip');
    expect(html).not.toContain('<b>');
  });

  it('shows one open pick as a card and the others as a line each, kind and why under the title', () => {
    const html = render(agenda({ items: [
      item('pr:owner/repository#612', 'open', { reason: 'unfinished', action: 'merge', target: pull('owner/repository', 612) }),
      item('pr:owner/repository#618', 'open', { reason: 'unfinished', action: 'rerun', why: '3 checks failed on your last push', target: pull('owner/repository', 618) }),
    ] }));
    expect(html.match(/assistant-card is-pick/g)).toHaveLength(1);
    expect(html.match(/class="pick-row"/g)).toHaveLength(1);
    expect(html).toMatch(/Unfinished · <span class="repo-avatar"[^>]*aria-label="owner\/repository"[^>]*>O<\/span>repository#618 · 3 checks failed on your last push/);
    expect(html).toContain('<span class="today-progress" title="0 done · 2 open">');
  });

  it('names its button after what it does, says what holds it, and spins while something works on it', () => {
    const one = (extra: Partial<AgendaItemDto>) => render(agenda({ items: [item('pr:owner/repository#612', 'open', { reason: 'unfinished', target: pull('owner/repository', 612), ...extra })] }));
    // Merge and Mark ready only open the pull request, so their button says Open; Rerun checks reruns them.
    expect(one({ action: 'merge' })).toContain('>Open</button>');
    const rerun = one({ action: 'rerun', note: 'CI Autofix is paused. Ask someone with write access to rerun the failed job.' });
    expect(rerun).toContain('Rerun checks</button>');
    expect(rerun).toContain('CI Autofix is paused. Ask someone with write access to rerun the failed job.');
    // A running pick shows a spinning Running badge that says what runs.
    const running = one({ action: 'mark_ready', running: 'Its checks are running.' });
    expect(running).toContain('>Open</button>');
    expect(running).toContain('title="Its checks are running."');
    expect(running.match(/assistant-state__spin/g)).toHaveLength(1);
  });

  it('keeps a pick done or set aside as one line where it stood, with Up next under the pick it followed', () => {
    const html = render(agenda({ items: [
      item('pr:owner/repository#612', 'done', { doneText: 'Merged', reason: 'unfinished', target: pull('owner/repository', 612) }),
      item('pr:owner/repository#618', 'open', { upNextOf: 'pr:owner/repository#612', target: pull('owner/repository', 618) }),
      item('pr:owner/repository#41', 'tomorrow', { target: pull('owner/repository', 41) }),
      item('pr:owner/repository#57', 'less', { reason: 'explore', target: pull('owner/repository', 57) }),
    ] }));
    expect(html.indexOf('pick-line is-done is-merged')).toBeLessThan(html.indexOf('Up next'));
    expect(html).toContain('same area as #612');
    expect(html).toContain('class="assistant-receipt pick-line is-tomorrow"');
    expect(html).toContain('Less like this</span>');
    expect(html.match(/>Undo</g)).toHaveLength(2);
    expect(html).not.toContain('All caught up');
  });

  it('tells an ask by what its newest activity says, and offers Got it beside Tomorrow', () => {
    const read = {
      subject: 'pr:owner/repository#31377', newest: '2026-10-16T08:00:00Z', at: '2026-10-16T08:01:00Z', needsYou: true,
      happening: 'riley asks whether deletes need the same retry limit.', why: 'It replies to your review comment.', actions: [],
    };
    const html = render(agenda({ items: [item('pr:owner/repository#31377', 'open')], reads: { 'pr:owner/repository#31377': read } }));
    expect(html).toContain('riley asks whether deletes need the same retry limit.');
    expect(html).toContain('It replies to your review comment.');
    expect(html).not.toContain('riley asked for your review');
    expect(html).toContain('Got it');
  });

  it('puts activity that asks nothing in an FYI group after the picks, and a Got it as one line', () => {
    const html = render(agenda({ items: [
      item('a', 'open'),
      item('b', 'fyi', { doneText: 'sam thanked you for the review.', doneAt: '2026-10-16T08:00:00Z' }),
      item('c', 'seen', { doneText: 'Got it', doneAt: '2026-10-16T08:05:00Z' }),
    ] }));
    expect(html).toContain('aria-label="FYI"');
    expect(html.indexOf('sam thanked you for the review.')).toBeGreaterThan(html.indexOf('Review a'));
    expect(html).toContain('pick-line is-seen');
    expect(html).toContain('Got it');
  });

  it('ends with All caught up and what got done once nothing is open', () => {
    const html = render(agenda({ items: [item('a', 'done', { doneText: 'Review submitted' }), item('b', 'tomorrow')] }));
    expect(html).toContain('All caught up');
    expect(html).toContain('title="1 finished today"');
    expect(html).toContain('title="1 set aside"');
    expect(render(agenda())).toContain('Nothing picked today');
  });

  it('names the key on a workspace Home without its repository', () => {
    expect(render(agenda({ items: [item('pr:owner/repository#31377', 'open')] }), 'workspace')).toMatch(/class="pick-number"[^>]*>#31377<\/button>/);
  });
});

describe('a kept lesson on a pick', () => {
  const lessons = { 'owner/repository:plugin/storage': { text: 'Close every reader you open.', from: '#12', at: '2026-11-13T12:00:00Z' } };

  it('recalls the newest lesson kept in the pick\'s area in one line, with where it came from on hover', () => {
    const html = render(agenda({ items: [item('pr:owner/repository#1', 'open')], lessons }));
    expect(html).toContain('<div class="pick-lesson" title="Close every reader you open.\nkept from #12 · Nov 13">');
    expect(html.indexOf('pick-why')).toBeLessThan(html.indexOf('pick-lesson'));
    expect(html.indexOf('pick-lesson')).toBeLessThan(html.indexOf('assistant-actions'));
  });

  it('shows nothing for a pick in another area', () => {
    expect(render(agenda({ items: [item('pr:owner/repository#1', 'open', { area: 'owner/repository:docs' })], lessons }))).not.toContain('pick-lesson');
  });
});

describe('the workspace composer', () => {
  it('offers today\'s open picks for this repository first among its starting points', () => {
    const value = agenda({ items: [
      item('work:w22', 'open', { action: 'start', reason: 'unfinished', title: 'Expose snapshot id', why: 'Next in Snapshot metadata' }),
      item('pr:owner/repository#31390', 'done', { title: 'Fix the checks' }),
    ] });
    const today: TodayAgenda = { agenda: value, error: null, mark: () => {}, gotIt: () => {}, start: async () => {}, hold: async () => {}, reload: () => {} };
    const html = renderToStaticMarkup(
      <AgentHomeView repository="owner/repository" workspaceId="ws1" laneId="codex" providers={[]} tasks={[]} models={[]} selection={null} draft=""
        blocker={null} onDraftChange={() => {}} onSelectProvider={() => {}} onSelectModel={() => {}} onCreate={() => {}} onOpenTask={() => {}}
        onOpenReview={() => {}} onShowAll={() => {}} today={today} />,
    );
    expect(html).toContain('class="today-start-label"');
    expect(html).toContain('title="Next in Snapshot metadata"');
    expect(html).toContain('Expose snapshot id');
    const chips = html.slice(html.indexOf('today-start-label'), html.indexOf('agt-compose'));
    expect(chips).toContain('Expose snapshot id');
    expect(chips).not.toContain('Fix the checks');
  });
});

describe('finishes', () => {
  const finish = (effort: number, extra: Partial<FinishDto> = {}): FinishDto => ({
    kind: 'shipped', effort, lines: 640, rounds: 2, repairs: 0, daysOpen: 11, unblocked: null, story: [],
    area: { key: 'owner/repository:plugin/storage', before: 34, added: effort, level: 'regular', levelChanged: true }, ...extra,
  });
  const at = (minutesAgo: number) => new Date(Date.now() - minutesAgo * 60_000).toISOString();

  it('shows a recent finish of effort 4 or more as a card with its story and growth', () => {
    const story: FinishDto['story'] = [{ kind: 'opened', at: '2026-11-02T09:00:00Z', round: 0 }, { kind: 'round', at: '2026-11-05T09:00:00Z', round: 1 },
      { kind: 'fixed', at: '2026-11-06T09:00:00Z', round: 0 }, { kind: 'round', at: '2026-11-08T09:00:00Z', round: 2 },
      { kind: 'merged', at: '2026-11-13T09:00:00Z', round: 0 }];
    const html = render(agenda({ items: [item('pr:owner/repository#12', 'done', { doneText: 'Merged', doneAt: at(5), finish: finish(9, { story }) })] }));
    expect(html).toContain('Shipped · owner/repository#31377 · L · 640 lines');
    expect(html.match(/done-story__node/g)).toHaveLength(5);
    // A fixed check sits between the rounds, as a wrench.
    expect(html).toContain('2 review rounds, 1 failed check fixed, merged');
    expect(html).toContain('class="done-story__node is-fixed" title="Failed checks fixed, Nov 6"');
    expect(html).toContain('11 days');
    expect(html).toContain('+9</span><span class="done-area__level">Regular</span>');
    expect(html.match(/<span style="animation-delay/g)).toHaveLength(9);
  });

  it('puts the day\'s drafted lesson on its fresh done card, and a kept one as a gain row', () => {
    const done = item('pr:owner/repository#12', 'done', { doneText: 'Merged', doneAt: at(5), finish: finish(6) });
    const text = 'Read snapshot ids from committed metadata, not the staged copy.';
    const drafted = render(agenda({ items: [done], lesson: { subject: 'owner/repository#31377', text, state: 'drafted' } }));
    expect(drafted).toContain(`<span class="done-lesson__text">${text}</span>`);
    expect(drafted).toContain('Keep</button>');
    expect(drafted).toContain('Edit</button>');
    expect(drafted).toContain('aria-label="Discard"');
    const kept = render(agenda({ items: [done], lesson: { subject: 'owner/repository#31377', text, state: 'kept' } }));
    expect(kept).toContain(`<div class="done-gain" title="${text}">`);
    expect(kept).toContain('Lesson kept from #31377');
    expect(kept).not.toContain('Keep</button>');
    // A draft for another change stays off this card.
    expect(render(agenda({ items: [done], lesson: { subject: 'owner/repository#9', text, state: 'drafted' } }))).not.toContain('done-lesson');
  });

  it('keeps an older or small finish as a line with its ticks and whom it unblocked', () => {
    const review = finish(3, { kind: 'review', unblocked: 'riley', area: null });
    const html = render(agenda({ items: [
      item('a', 'done', { doneText: 'Merged', doneAt: at(5), finish: review }),
      item('b', 'done', { doneText: 'Merged', doneAt: at(120), finish: finish(9) }),
    ] }));
    expect(html).not.toContain('done-story');
    expect(html).toContain('Review merged</span>');
    expect(html).toContain('aria-label="Unblocked riley"');
    expect(html.match(/class="effort-ticks"/g)).toHaveLength(2);
  });

  it('opens the story a finish is told in from its card and from its line', () => {
    const stories = { 'owner/repository#31377': { workspaceId: 'ws1', artifactId: 'a1' } };
    const done = (minutes: number) => item('a', 'done', { doneText: 'Merged', doneAt: at(minutes), finish: finish(9) });
    expect(render(agenda({ items: [done(5)], stories }))).toContain('class="assistant-text-button story-button" title="Read the story of this work">');
    expect(render(agenda({ items: [done(120)], stories }))).toContain('title="Read the story of this work" aria-label="Read the story of this work"');
    expect(render(agenda({ items: [done(120)] }))).not.toContain('story-button');
  });

  it('marks a run of three finishes once a 30-minute pause ends it', () => {
    const run = [70, 60, 45].map((minutes, index) => item(`p${index}`, 'done', { doneAt: at(minutes), finish: finish(index + 3) }));
    expect(stretchOf(run, Date.now())?.run).toHaveLength(3);
    expect(stretchOf(run, Date.now())?.hardest.ref).toBe('p2');
    // A finish still warm means the run goes on; a long gap starts a new run.
    expect(stretchOf([...run.slice(0, 2), item('p2', 'done', { doneAt: at(10), finish: finish(5) })], Date.now())).toBeNull();
    expect(stretchOf([item('old', 'done', { doneAt: at(300), finish: finish(2) }), ...run.slice(1)], Date.now())).toBeNull();
    const html = render(agenda({ items: [...run, item('next', 'open')] }));
    expect(html).toContain('3 done');
    expect(html).toContain('Next #31377');
  });
});

describe('Today’s card', () => {
  it('says from the calendar how long the user is free or busy', () => {
    const at = (clock: string) => new Date(`2026-10-16T${clock}:00`).getTime();
    const day = (extra: Partial<AgendaCalendarDto> = {}): AgendaCalendarDto => ({ state: 'used', busyHours: 2, allDay: false, free: [],
      busy: [{ from: '14:30', to: '15:30' }, { from: '11:00', to: '12:00' }], ...extra });
    expect(freeText(day(), at('09:40'))).toBe('Free until 11:00');
    expect(freeText(day(), at('11:00'))).toBe('Busy until 12:00');
    expect(freeText(day(), at('15:30'))).toBe('Free for the rest of the day');
    expect(freeText(day(), at('19:00'))).toBeNull();
    expect(freeText(day({ allDay: true }), at('09:40'))).toBeNull();
    expect(freeText(null, at('09:40'))).toBeNull();
  });

  it('puts the largest change first and the tests last, and names a file by its folder only where two share a name', () => {
    const file = (filename: string, additions: number) => ({ filename, status: 'modified', additions, deletions: 0, patch: null });
    const sorted = sortFiles([file('src/a/index.ts', 2), file('src/a/index.test.ts', 40), file('src/b/index.ts', 9), file('src/b/Page.tsx', 5)]);
    const names = ownNames(sorted.main.map(each => each.filename));
    expect(sorted.main.map(each => names(each.filename))).toEqual(['b/index.ts', 'Page.tsx', 'a/index.ts']);
    expect(sorted.tests.map(each => each.filename)).toEqual(['src/a/index.test.ts']);
    // A change to tests alone is about them.
    expect(sortFiles([file('src/a/index.test.ts', 40)])).toMatchObject({ count: 1, main: [{ filename: 'src/a/index.test.ts' }], tests: [] });
  });

  it('says the newest thing someone did on the pull request, and whether it still waits for a review', () => {
    const now = new Date().toISOString();
    const pull = pr({ author: 'leo-brandt', createdAt: now });
    const said = (...activity: ReturnType<typeof timelineActivity>[]) => lastSaid(pullEvents({ pull, activity }), pull);
    expect(said()).toMatch(/^leo-brandt opened it .+\. Nobody has reviewed it yet$/);
    expect(said(timelineActivity({ actor: 'kenji-mori', eventType: 'reviewed', timestamp: now, remoteId: 1 }, { state: 'APPROVED' }))).toMatch(/^kenji-mori approved it [^.]+$/);
    expect(lastSaid([], null)).toBeNull();
  });
});
