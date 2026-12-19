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
import { requestRows, waitedEvents } from './DecisionTimeline';
import { AnswerField, DecisionHead, withPeople } from './HomeCard';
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
    expect(html).toContain('Needs you To agree it brings those commits in first.');
    expect(html).toMatch(/Its last message .* Publication was refused: the branch moved\./);
    expect(html).not.toContain('Why it’s asking');
  });
});

describe('A decision card’s shared parts', () => {
  it('marks the user’s own pull request with a you-mark on its icon, and names no kind in words', () => {
    const head = (yours: boolean) => renderToStaticMarkup(<DecisionHead mark={GitPullRequest} kind="Pull request" yours={yours} title="Keep the review draft"
      ask={{ icon: FileDiff, tone: 'needs', text: 'riley requested changes' }} needs="A fix, or a reply that says why not." />);
    const own = head(true);
    expect(own).toContain('role="img" aria-label="Your pull request" title="Your pull request"');
    expect(own).toContain('decision-card__yours');
    expect(words(own)).toBe('Keep the review draft riley requested changes Needs you A fix, or a reply that says why not.');
    const theirs = head(false);
    expect(theirs).toContain('aria-label="Pull request"');
    expect(theirs).not.toContain('decision-card__yours');
    expect(renderToStaticMarkup(<DecisionHead mark={ListChecks} kind="Task" title="Cache manifests" ask={{ icon: CircleQuestionMark, tone: 'needs', text: 'Which key?' }} />))
      .not.toContain('Needs you');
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

  it('lists what others did while it waited, oldest first, with their words and commits under each', () => {
    const rows = [
      { id: 'pull:commented:1', at: '2026-12-18T18:00:00Z', label: 'sam · Comment', text: 'Before it asked.' },
      { id: 'pull:commented:2', at: '2026-12-18T20:05:00Z', label: 'sam · Comment', text: 'Could the retry **wait** for my test?' },
      { id: 'pull:commit:c9d0e1f', at: '2026-12-19T18:16:00Z', label: 'riley · Commit c9d0e1f', text: 'Test a delete and reinsert\n\nbody' },
    ];
    const events = waitedEvents(rows, question.occurredAt, 'owner/repository');
    // People are named as people: green and underlined.
    expect(events.map(event => [renderToStaticMarkup(<>{event.actor}</>), event.action]))
      .toEqual([['<span class="person-name">sam</span>', 'commented'], ['<span class="person-name">riley</span>', 'committed']]);
    const html = words(renderToStaticMarkup(<QuestionContext since={{ title: 'On #1663 while it waited', events }} />));
    expect(html).toMatch(/sam commented Could the retry wait for my test\? .*riley committed c9d0e1f Test a delete and reinsert$/);
    expect(renderToStaticMarkup(<QuestionContext since={{ title: 'On #1663 while it waited', events }} />)).toContain('<strong>wait</strong>');
  });
});

describe('Another live request on the same work', () => {
  it('is answered from the review that asked for changes, which stands for its own row', () => {
    const select = () => {};
    const rows = [
      { id: 'agenda:pr:owner/repository#1663:fix:2026', at: '2026-12-17T11:21:00Z', label: 'Changes requested', text: 'sam asked for changes' },
      { id: 'pull:reviewed:9', at: '2026-12-17T11:20:00Z', label: 'sam · Changes requested', text: 'Please add a test.' },
      { id: 'agenda:pr:owner/repository#1663:reply:2026', at: '2026-12-16T09:00:00Z', label: 'Mention', text: 'sam asks which key to use' },
    ];
    const asks = new Map([[rows[0].id, select], [rows[2].id, select]]);
    const { rows: shown, links } = requestRows(rows, asks);
    expect(shown.map(row => row.id)).toEqual(['pull:reviewed:9', rows[2].id]);
    expect([...links.keys()].sort()).toEqual(['pull:reviewed:9', rows[2].id].sort());
    expect(requestRows(rows.slice(2), asks).links.get(rows[2].id)).toBe(select);
  });
});
