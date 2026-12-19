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
import { QuestionContext } from '@shifting/ui/slate';
import { CircleQuestionMark, FileDiff, GitPullRequest, ListChecks } from 'lucide-react';
import { NoticeCard } from '../assistant/Cards';
import type { ResultDigest } from '../assistant/results';
import type { AppNotice } from '../notices/contracts';
import { pr, timelineActivity, timelineComment } from '../pulls/fixtures/pullRequest';
import { requestRows, type TimelineRow } from './DecisionTimeline';
import { waitedEvents } from './PullActivity';
import { pullEvents } from './pullTimeline';
import { AnswerField, DecisionHead, beyondAsk, firstWords, withPeople } from './HomeCard';
import { HoldContext } from './hold';
import { toolWords } from './taskActivity';
import { stepTime } from './today';

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();

const question: AppNotice = {
  delivery: 'INTERRUPT', deliveryReason: '', id: 'question:turn-1', kind: 'QUESTION', taskId: 'task-1', workspaceId: 'ws1', turnId: 'turn-1', reviewId: null,
  title: 'Preserve sequence-group resets', pullRequest: 'owner/repository#1663', pullRequestTitle: 'Align first_value in sequence groups', changes: null, laneId: 'codex',
  occurredAt: '2026-12-18T18:38:00Z', repository: 'owner/repository', message: 'How should Dev agent go on?',
  report: { delivery: 'INTERRUPT', deliveryReason: '', state: 'WAITING', noticeId: 'question:turn-1', target: null, sourceTurnId: 'turn-1', outcome: null, evidence: [], ruleActions: [],
    assessment: 'To agree it brings those commits in first.' },
} as unknown as AppNotice;

const digest = (options: string[]): ResultDigest => ({ noticeId: question.id, host: 'GitHub', pull: null, review: null, report: null, options, asked: null,
  answer: 'How should Dev agent go on? Publication was refused: the branch moved.' });

const onHome = (options: string[]) => renderToStaticMarkup(<HoldContext.Provider value={{ hold: () => {} }}>
  <NoticeCard notice={question} digest={digest(options)} onOpen={() => {}} onClear={() => {}} />
</HoldContext.Provider>);

describe('The decision card', () => {
  it('offers a single answer as the way forward the agent proposes, and goes ahead with it', () => {
    const html = onHome(['Bring in the commits, then publish once more']);
    expect(words(html)).toContain('Bring in the commits, then publish once more The one way forward Dev agent proposes. Proposed');
    expect(html).not.toContain('role="radio"');
    expect(html).toMatch(/class="[^"]*assistant-button is-primary[^"]*"[^>]*><svg[^>]*lucide-check[^]*?<\/svg>Go ahead<\/button>/);
    expect(html).not.toContain('Send answer');
  });

  it('offers two answers as a choice sent with Send answer, the agent’s pick marked', () => {
    const html = onHome(['Hash the lockfile with the manifest', 'Keep hashing only the manifest']);
    expect(html.match(/role="radio"/g)).toHaveLength(2);
    expect(words(html)).toContain('Hash the lockfile with the manifest Recommended');
    expect(html).toContain('Send answer');
    expect(html).not.toContain('Go ahead');
  });

  it('says what it needs from the Assistant’s read, and keeps the agent’s words for the end of its context', () => {
    const html = words(onHome(['Bring in the commits']));
    expect(html).toContain('To agree it brings those commits in first.');
    expect(html).toMatch(/Its last message .* Publication was refused: the branch moved\./);
    expect(html).not.toContain('Why it’s asking');
  });
});

describe('A decision card’s shared parts', () => {
  it('marks the user’s own pull request with a you-mark on its icon, and names no kind in words', () => {
    const head = (yours: boolean) => renderToStaticMarkup(<DecisionHead mark={GitPullRequest} kind="Pull request" yours={yours} title="Keep the review draft"
      ask={{ icon: FileDiff, tone: 'needs', text: 'riley requested changes' }} needs="Fix it, or reply with why not." />);
    const own = head(true);
    expect(own).toContain('role="img" aria-label="Your pull request" title="Your pull request"');
    expect(own).toContain('decision-card__yours');
    expect(words(own)).toMatch(/^Keep the review draft riley requested changes \. Fix it, or reply with why not\./);
    const theirs = head(false);
    expect(theirs).toContain('aria-label="Pull request"');
    expect(theirs).not.toContain('decision-card__yours');
    expect(renderToStaticMarkup(<DecisionHead mark={ListChecks} kind="Task" title="Cache manifests" ask={{ icon: CircleQuestionMark, tone: 'needs', text: 'Which key?' }} />))
      .not.toContain('decision-card__rest');
  });

  it('says what the ask already said only once', () => {
    const ask = 'Shifting refused to publish a1b2c3d to #58.';
    expect(beyondAsk(ask, 'Shifting refused to publish `a1b2c3d` to #58. Its branch showed `e0d6b5f` just before. Nobody knows why.'))
      .toBe('Its branch showed `e0d6b5f` just before. Nobody knows why.');
    expect(beyondAsk(ask, 'Shifting refused to publish `a1b2c3d` to #58')).toBe('');
    expect(beyondAsk(ask, 'Agree that it brings the commits in first.')).toBe('Agree that it brings the commits in first.');
    const html = renderToStaticMarkup(<DecisionHead mark={ListChecks} kind="Task" title="Cache manifests" needs="Which key? The branch showed `e0d6b5f`; sam saw it."
      people={['sam']} ask={{ icon: CircleQuestionMark, tone: 'needs', text: 'Which key?' }} />);
    expect(html).toContain('<span class="decision-card__question">Which key?</span> <span class="decision-card__rest">The branch showed <code>e0d6b5f</code>; <span class="person-name">sam</span> saw it.</span>');
  });

  it('keeps the title with its arrow, and the ask under it, for the top of the window', () => {
    const html = renderToStaticMarkup(<DecisionHead mark={ListChecks} kind="Task" title="Cache manifests" facts="asked 2h ago" needs="Both work." open={{ label: 'Open task', run: () => {} }}
      ask={{ icon: CircleQuestionMark, tone: 'needs', text: 'Which key?' }} />);
    const bar = html.slice(html.indexOf('decision-card__bar'));
    expect(words(`<div class="${bar}`)).toBe('Cache manifests Which key? Both work.');
    expect(bar).toContain('aria-label="Open task"');
  });

  it('cuts a long ask there at about 100 words, with the rest a click away', () => {
    const bar = (ask: number, needs: number) => {
      const html = renderToStaticMarkup(<DecisionHead mark={ListChecks} kind="Task" title="Cache manifests" needs={needs === 0 ? undefined : `${'more '.repeat(needs - 1)}end.`}
        ask={{ icon: CircleQuestionMark, tone: 'needs', text: `${'word '.repeat(ask - 1)}last.` }} />);
      const shown = words(`<div class="${html.slice(html.indexOf('decision-card__bar'))}`);
      return { count: shown.replace('Cache manifests', '').replace('Show all', '').trim().split(/\s+/).length, link: shown.endsWith('Show all'), shown };
    };
    expect(bar(40, 30)).toMatchObject({ count: 70, link: false });
    // A few words over are shown rather than a link for them.
    expect(bar(60, 48)).toMatchObject({ count: 108, link: false });
    expect(bar(60, 90)).toMatchObject({ count: 100, link: true });
    expect(bar(150, 20)).toMatchObject({ count: 100, link: true });
    expect(bar(150, 20).shown).toContain('word… Show all');
  });

  it('cuts words without leaving half a code span', () => {
    expect(firstWords('Keep `a b c` whole', 4)).toBe('Keep `a b c`…');
    expect(firstWords('Keep `a b c` whole', 3)).toBe('Keep a b…');
    expect(firstWords('Short enough', 2)).toBe('Short enough');
  });

  it('draws the people the words name as people, never the user', () => {
    const html = renderToStaticMarkup(<p>{withPeople('sam asks whether riley’s key is right; ask Sam again', ['sam', 'riley'])}</p>);
    expect(html).toBe('<p><span class="person-name">sam</span> asks whether <span class="person-name">riley</span>’s key is right; ask <span class="person-name">Sam</span> again</p>');
    expect(renderToStaticMarkup(<p>{withPeople('samantha asked', ['sam'])}</p>)).toBe('<p>samantha asked</p>');
  });

  it('marks a drafted reply in its field until the words are the user’s own', () => {
    const field = (drafted?: string) => renderToStaticMarkup(<AnswerField value="Keyed by content now." label="Your reply" drafted={drafted} onChange={() => {}} />);
    expect(field('Drafted')).toContain('class="answer-field is-drafted"');
    expect(words(field('Drafted'))).toBe('Keyed by content now. Drafted');
    expect(field()).not.toContain('Drafted');
  });
});

describe('The question’s context', () => {
  it('names a tool by words, not its raw name', () => {
    expect(toolWords('read_pull_request_ci')).toBe('Read pull request CI');
    expect(toolWords('list_prs_on_branch')).toBe('List prs on branch');
    expect(toolWords('Read src/mirror/download.ts')).toBe('Read src/mirror/download.ts');
    expect(toolWords('read')).toBe('read');
  });

  it('dates a step from another day', () => {
    const now = Date.parse('2026-12-19T12:00:00');
    expect(stepTime('2026-12-19T09:05:00', now)).toBe('09:05');
    expect(stepTime('2026-12-18T18:37:00', now)).toBe('Dec 18 · 18:37');
  });

  it('lists what others did while it waited, oldest first, with their words, commits and threads under each', () => {
    const comment = (remoteId: number, at: string, body: string) => timelineActivity({ actor: 'sam', eventType: 'commented', timestamp: at, remoteId, body });
    const thread = timelineActivity({ actor: 'riley', timestamp: '2026-12-18T17:00:00Z', remoteId: 60 }, { path: 'src/key.ts', line: 4, comments: [
      timelineComment({ remoteId: 60, actor: 'riley', timestamp: '2026-12-18T17:00:00Z', body: 'Which key?' }),
      timelineComment({ remoteId: 61, actor: 'sam', timestamp: '2026-12-19T19:00:00Z', inReplyToId: 60, body: 'The content hash.' })] });
    const activity = [thread, comment(1, '2026-12-18T18:00:00Z', 'Before it asked.'), comment(2, '2026-12-18T20:05:00Z', 'Could the retry **wait** for my test?'),
      timelineActivity({ actor: 'riley', eventType: 'committed', timestamp: '2026-12-19T18:16:00Z', remoteId: null },
        { commitSha: 'c9d0e1f2a3b4', commitMessage: 'Test a delete and reinsert\n\nbody', actorAvatarUrl: 'https://example.test/riley.png' })];
    const drawing = { pull: pr({}), viewer: 'you', webBaseUrl: undefined, onUpdate: () => {} };
    const events = waitedEvents(pullEvents({ pull: null, activity }), question.occurredAt, drawing);
    const html = renderToStaticMarkup(<QuestionContext since={{ title: 'On #1663 while it waited', events }} />);
    expect(words(html)).toMatch(/sam commented Could the retry wait for my test\? .*riley committed c9d0e1f Test a delete and reinsert.*sam replied to riley .*src\/key\.ts.*Which key\?.*The content hash\./);
    expect(words(html)).not.toContain('Before it asked.');
    expect(html).toContain('<strong>wait</strong>');
  });
});

describe('Another live request on the same work', () => {
  it('is answered from the review that asked for changes, which stands for its own row', () => {
    const select = () => {};
    const own = (id: string, at: string, label: string, text: string): TimelineRow => ({ kind: 'own', id, at, place: Date.parse(at), entry: { id, at, label, text } });
    const [review] = pullEvents({ pull: null, activity: [timelineActivity({ actor: 'sam', eventType: 'reviewed', timestamp: '2026-12-17T11:20:00Z', remoteId: 9,
      body: 'Please add a test.' }, { state: 'CHANGES_REQUESTED' })] });
    const rows: TimelineRow[] = [own('agenda:pr:owner/repository#1663:fix:2026', '2026-12-17T11:21:00Z', 'Changes requested', 'sam asked for changes'),
      { kind: 'pull', id: review.id, at: review.at, place: review.place, event: review }, own('agenda:pr:owner/repository#1663:reply:2026', '2026-12-16T09:00:00Z', 'Mention', 'sam asks which key to use')];
    const asks = new Map([[rows[0].id, select], [rows[2].id, select]]);
    const { rows: shown, links } = requestRows(rows, asks);
    expect(shown.map(row => row.id)).toEqual([review.id, rows[2].id]);
    expect([...links.keys()].sort()).toEqual([review.id, rows[2].id].sort());
    expect(requestRows(rows.slice(2), asks).links.get(rows[2].id)).toBe(select);
  });
});
