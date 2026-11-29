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
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { createFixtureRoot } from '../../../fixtures/reactFixture';
import type { Bridge } from '../../../types';
import { assert, changeInput, settle } from '../../../fixtures/harness';
import AgentReviewTab from '../AgentReviewTab';
import type { AgentReviewDto } from '../contracts';
import { reviewFixture, runningReviewFixture } from './review';
import { errorMessage } from '../../../errorMessage';

export async function run(): Promise<{ name: string; error?: string }[]> {
  const previous = window.bridge;
  const { host, root, dispose } = createFixtureRoot();
  const results: { name: string; error?: string }[] = [];
  const completed = reviewFixture();
  let saved: AgentReviewDto = completed;
  let finish: (value: AgentReviewDto) => void = () => {};
  let fail: (error: Error) => void = () => {};
  let show: (review: AgentReviewDto) => void = () => {};
  let resumes = 0;
  const questions: Parameters<Bridge['askAgentReview']>[] = [];
  const bridge = {
    getAgentReview: async () => saved,
    askAgentReview: async (...args) => {
      questions.push(args);
      saved = { ...saved, activeTurn: { id: 'question-turn', state: 'RUNNING', startedAt: null, cancellationRequestedAt: null },
        task: { ...saved.task, mutationClaim: 'TURN' } };
      return saved;
    },
    updateAgentReview: (id: string) => {
      assert(id === saved.id, 'Update the selected review');
      return new Promise<AgentReviewDto>((resolve, reject) => {
        finish = value => { saved = value; resolve(value); };
        fail = reject;
      });
    },
    resumeAgentReview: (id: string) => {
      assert(id === saved.id, 'Resume the selected review');
      resumes++;
      return new Promise<AgentReviewDto>((resolve, reject) => {
        finish = value => { saved = value; resolve(value); };
        fail = reject;
      });
    },
  } satisfies Pick<Bridge, 'getAgentReview' | 'askAgentReview' | 'updateAgentReview' | 'resumeAgentReview'>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  const mount = (initial = completed) => {
    saved = initial;
    function Surface() {
      const [review, setReview] = useState<AgentReviewDto>(initial);
      show = setReview;
      return <AgentReviewTab workspaceId={review.workspaceId} viewer={null} review={review} onReviewChange={setReview}
        ownStream={false} focusFindingId={null} onNavigateToChanges={() => {}} />;
    }
    flushSync(() => root.render(<Surface />));
  };
  const buttons = (label: string) => [...host.querySelectorAll<HTMLButtonElement>('button')].filter(button => button.textContent === label);
  // The result of a deliberate update; a running review's own progress row is a status too.
  const notice = () => host.querySelector('.sm-row.is-top[role="status"]');
  const headButton = (selector: string) => {
    const button = host.querySelector<HTMLButtonElement>(`.rh ${selector}`);
    assert(button !== null && !button.disabled, `${selector} must be available in the review head`);
    return button;
  };
  const click = async (label = 'Review again') => {
    const button = buttons(label)[0];
    assert(button !== undefined && !button.disabled, `${label} must be available`);
    button.click(); await settle();
    const checking = buttons('Checking…');
    assert(checking.length > 0 && checking.every(item => item.disabled), 'Show checking and prevent duplicate updates until the response arrives');
    assert(checking.every(item => item.getAttribute('aria-busy') === 'true'), 'Mark the checking action busy while the response is awaited');
    assert(notice() === null, 'Clear the previous result while checking');
  };
  const scenario = async (name: string, test: () => Promise<void>) => {
    try { await test(); results.push({ name }); }
    catch (cause) { results.push({ name, error: errorMessage(cause) }); }
    finally { flushSync(() => root.render(null)); }
  };
  try {
    // Evidence is offered only for a run that recorded some.
    const asked = { ...completed, runs: [{ ...completed.runs[0], evidence: completed.findings[0].evidence }] };
    for (const kind of ['a finding', 'the whole review']) {
      await scenario(`Asking about ${kind} keeps the findings and the open panel`, async () => {
        mount({ ...asked, messages: [] }); await settle();
        const card = () => host.querySelector('.fc');
        const panels = () => [...host.querySelectorAll('section.sm-panel')].map(panel => panel.getAttribute('aria-label')).join();
        const shows = (panel: string) => panels() === panel && (card()?.getBoundingClientRect().height ?? 0) > 0;
        assert(shows(''), 'A completed review must show its findings without opening a panel');
        const whole = kind === 'the whole review';
        const own = whole ? 'Ask the reviewer' : '';
        if (whole) headButton('[aria-label="Ask the reviewer"]').click();
        else [...card()?.querySelectorAll<HTMLButtonElement>('.fc-act') ?? []].find(button => button.textContent === 'Ask')?.click();
        await settle();
        const form = whole ? host.querySelector('section.sm-panel[aria-label="Ask the reviewer"]') : card();
        const input = form?.querySelector<HTMLTextAreaElement>(whole ? 'textarea[aria-label="Ask the reviewer about the whole review"]' : 'textarea');
        assert(form != null && input != null, 'Asking must open a private composer');
        changeInput(input, 'Explain the suggested change'); await settle();
        const before = questions.length;
        if (whole) [...form.querySelectorAll('button')].find(button => button.textContent === 'Ask')?.click();
        else input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true, bubbles: true, cancelable: true }));
        await settle();
        assert(questions.length === before + 1 && questions[before][1] === (whole ? null : asked.findings[0].id) && questions[before][3] === 'Explain the suggested change',
          'Keyboard and button submission must each send one question, about the finding or about no finding');
        assert(shows(own), 'Starting a reviewer answer must keep the findings and the question’s own place visible');
        flushSync(() => show(asked));
        assert(shows(own), 'Finishing the answer must keep the findings visible');
        const chosen = whole ? 'Evidence' : 'Activity';
        headButton(whole ? '.sm-ibc[title^="Evidence"]' : '[aria-label="Activity"]').click();
        await settle();
        flushSync(() => show(saved));
        assert(shows(chosen), 'Starting another answer must preserve an explicitly opened panel');
        flushSync(() => show(asked));
        assert(shows(chosen), 'Finishing another answer must preserve an explicitly opened panel');
      });
    }
    await scenario('An unfinished review tries again from its failure row and remains retryable after an error', async () => {
      mount({ ...completed, runs: [{ ...completed.runs[0], state: 'FAILED', coverage: null, outcome: 'Provider rate limit' }] });
      const failure = [...host.querySelectorAll('.sm-rows > .sm-row.is-top')].find(row => row.textContent?.includes('The reviewer could not finish'));
      const rowButton = failure?.querySelector<HTMLButtonElement>('.sm-btn');
      assert(failure?.textContent?.includes('Provider rate limit') === true && rowButton?.textContent === 'Try again' && !rowButton.disabled,
        'Put the reason and the retry action beside the failure');
      rowButton.click(); await settle();
      assert(resumes === 1 && buttons('Try again').length === 0, 'Start one review attempt and prevent duplicate submissions');
      fail(new Error('Provider is still rate limited')); await settle();
      assert(host.querySelector('[role="alert"]')?.textContent === 'Provider is still rate limited', 'Keep the retry error visible');
      const headRetry = headButton('.sm-btn');
      assert(headRetry.textContent === 'Try again', 'Restore the retry action after a rejected attempt');
      headRetry.click(); await settle();
      finish(runningReviewFixture()); await settle();
      assert(Number(resumes) === 2 && buttons('Stop').length === 1 && buttons('Try again').length === 0,
        'Adopt the resumed review and replace recovery actions with Stop');
    });
    await scenario('An unchanged review confirms the check, clears on retry, and preserves errors', async () => {
      mount();
      assert(notice() === null, 'Only a deliberate update should show the result');
      await click(); finish(completed); await settle();
      assert(notice()?.textContent?.includes('Nothing new to review') === true, 'Confirm that the review already covers the changes');
      await click(); fail(new Error('Cannot fetch pull request')); await settle();
      assert(host.querySelector('[role="alert"]')?.textContent === 'Cannot fetch pull request' && notice() === null,
        'A failed refresh must show its error, not claim the review is current');
      await click(); finish(completed); await settle();
      assert(notice() !== null, 'A successful retry must show the result again');
      flushSync(() => show({ ...completed, observedHeadSha: 'new-head' }));
      assert(notice() === null, 'New commits must hide a stale up-to-date notice');
    });
    await scenario('The new-commits control explains when the previous review is reused', async () => {
      const head = 'new-head';
      mount({ ...completed, observedHeadSha: head });
      assert(host.querySelector('.rh__state')?.textContent?.startsWith('New commits') === true
        && buttons('Review latest').length === 1 && buttons('Review again').length === 0, 'New commits must turn the head’s one action into Review latest');
      await click('Review latest');
      finish({ ...completed, observedHeadSha: head, runs: [...completed.runs, {
        ...completed.runs[0], id: 'carried-run', ordinal: 2, headSha: head, worktreeTreeSha: null, priorHeadSha: completed.runs[0].headSha, turnIds: [],
      }] });
      await settle();
      assert(notice()?.textContent?.includes('previous review still applies') === true
        && notice()?.textContent?.includes('code and commit messages are unchanged') === true, 'Explain why no new agent turn started');
      flushSync(() => show({ ...completed, id: 'another-review' }));
      assert(notice() === null, 'Do not carry feedback into a different review');
    });
    const responses: [string, AgentReviewDto][] = [
      ['a running review', runningReviewFixture()],
      ['a queued input', { ...completed, queuedInputIds: ['queued-input'] }],
      ['a failed run', { ...completed, runs: [{ ...completed.runs[0], state: 'FAILED', outcome: 'Review failed' }] }],
      ['a new review that completed quickly', { ...completed, runs: [...completed.runs, { ...completed.runs[0], id: 'new-run', ordinal: 2, turnIds: ['new-turn'] }] }],
    ];
    for (const [name, response] of responses) {
      await scenario(`Do not report nothing new for ${name}`, async () => {
        mount(); await click(); finish(response); await settle();
        assert(notice() === null, 'Only a completed check with no new review work should report nothing new');
      });
    }
  }
  finally {
    dispose();
    Object.defineProperty(window, 'bridge', { configurable: true, value: previous });
  }
  return results;
}
