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
import { textButton, element as fixtureElement, assert, changeInput, settle } from '../../../fixtures/harness';
import ReviewFindingCard from '../ReviewFindingCard';
import { useFindingActions } from '../useFindingActions';
import { reviewDraftFixture, reviewFixture } from './review';
import type { AgentReviewDto, ReviewFindingDto } from '../contracts';
import { errorMessage } from '../../../errorMessage';

export async function run(): Promise<{ name: string; error?: string }[]> {
  const name = 'Whole-PR review prose stays editable and removable without changing private findings';
  const finding: ReviewFindingDto = { ...reviewFixture().findings[0], title: 'Clarify cancellation in the commit message',
    body: 'Queued loads are canceled when their last caller cancels; started loads run to completion.',
    severity: null, path: null, side: null, startLine: null, endLine: null, range: null, excerpt: [] };
  const other: ReviewFindingDto = { ...finding, id: 'other-finding', label: 'F-2', body: 'Describe the provider scope.' };
  const originalFindings = JSON.stringify([finding, other]);
  const originalBody = `Thanks for the change.\n\n${finding.body}\n\n${other.body}\n\nMy own closing note.`;
  let saved = reviewFixture({ findings: [finding, other], messages: [], draft: reviewDraftFixture({ body: originalBody, event: 'APPROVE', version: 4, updatedAt: finding.updatedAt }) });
  const requests: Parameters<Bridge['saveReviewDraft']>[] = [];
  const completions: Array<(failure?: Error) => void> = [];
  const previous = window.bridge;
  const bridge = {
    getAgentReview: async () => saved,
    getReviewDraft: async () => {
      assert(saved.draft !== null, 'The draft must exist');
      return saved.draft;
    },
    betterWords: async (text, repo, workspaceId) => {
      assert(text === originalBody && repo === saved.repo && workspaceId === saved.workspaceId,
        'Rewriting uses the outgoing text and the review workspace');
      return originalBody.replace('Thanks for the change.', 'Thank you for the update.');
    },
    saveReviewDraft: (...args) => {
      requests.push(args);
      return new Promise<NonNullable<typeof saved.draft>>((resolve, reject) => completions.push(failure => {
        if (failure) { reject(failure); return; }
        assert(saved.draft !== null, 'The draft must exist');
        assert(args[0] === saved.repo && args[1] === saved.number, 'Summary edits must retain the exact PR');
        if (args[2] !== saved.draft.version) { reject(new Error('Your pending review changed in another window; reload it')); return; }
        const draft = { ...saved.draft, body: args[3], event: args[4], version: args[2] + 1 };
        saved = { ...saved, draft };
        resolve(draft);
      }));
    },
    addReviewDraftFinding: async () => {
      assert(saved.draft !== null, 'The draft must exist');
      const draft = { ...saved.draft, body: `${saved.draft.body}\n\n${finding.body}`, version: saved.draft.version + 1 };
      saved = { ...saved, draft };
      return draft;
    },
  } satisfies Pick<Bridge, 'getAgentReview' | 'getReviewDraft' | 'saveReviewDraft' | 'addReviewDraftFinding' | 'betterWords'>;
  Object.defineProperty(window, 'bridge', { configurable: true, value: bridge });
  let replaceReview: (value: typeof saved) => void = () => {};
  function Surface() {
    const [review, setReview] = useState<AgentReviewDto>(saved);
    replaceReview = setReview;
    const { actions, busy } = useFindingActions({ review, onReviewChange: setReview, onNavigate: () => {} });
    return <ReviewFindingCard review={review} finding={review.findings[0]}
      viewerLogin="reviewer" viewerAvatarUrl={null} actions={actions} busy={busy} />;
  }
  const { host, root, dispose } = createFixtureRoot();
  const button = (text: string) => textButton(text, host);
  const input = () => {
    const value = fixtureElement<HTMLTextAreaElement>('textarea[aria-label="Review summary text"]', host, 'Edit must open the review summary composer');
    return value;
  };
  const write = async (text: string) => { changeInput(input(), text); await settle(); };
  const edit = async () => {
    fixtureElement<HTMLButtonElement>('.fc [aria-label="More actions"]', host).click(); await settle();
    const item = [...host.querySelectorAll<HTMLButtonElement>('.fc .sm-menu [role="menuitem"]')].find(each => each.textContent === 'Edit text before posting');
    assert(item !== undefined && !item.disabled, 'A finding in the review must offer to edit its outgoing text');
    item.click(); await settle();
  };
  const comment = () => fixtureElement('.fc__comment', host).textContent ?? '';
  const chip = () => host.querySelector('.fc .sm-chip')?.textContent ?? null;
  try {
    flushSync(() => root.render(<Surface />));
    assert(chip() === 'In my review' && comment().includes('Thanks for the change.') && comment().includes('My own closing note.'),
      'The finding must show its outgoing summary');
    await edit();
    assert(input().value === originalBody && document.activeElement === input(), 'Edit must seed and focus the entire saved summary');
    assert(input().closest('.fc .fc__compose') !== null && host.querySelector('.fc__foot') === null,
      'The summary editor must open in the card, in place of its actions');
    button('Preview').click(); await settle();
    assert(button('Better words').disabled, 'Rewriting is disabled in Preview');
    button('Preview').click(); await settle();
    button('Better words').click(); await settle();
    assert(input().value.includes('Thank you for the update.') && saved.draft?.body === originalBody && requests.length === 0,
      'Better words changes only the outgoing editor until Save');
    button('Discard').click(); await settle();
    assert(input().value === originalBody, 'Discard restores the outgoing text');
    await write('Discard this edit');
    button('Cancel').click(); await settle();
    assert(requests.length === 0 && saved.draft?.body === originalBody, 'Cancel must not change the saved summary');
    await edit();
    const edited = originalBody.replace('Thanks for the change.', 'Thanks; I have two small comments.');
    await write(edited);
    button('Save').click(); await settle();
    assert(Number(requests.length) === 1 && requests[0][3] === edited && requests[0][4] === 'APPROVE'
      && input().disabled && button('Cancel').disabled, 'Saving must preserve the chosen event and block edits while pending');
    completions[0](new Error('The review changed; retry.')); await settle();
    assert(input().value === edited && !input().disabled && host.textContent?.includes('The review changed; retry.') === true,
      'A failed save must keep the editor text and expose a retryable error');
    button('Save').click(); await settle();
    assert(JSON.stringify(requests[1]) === JSON.stringify(requests[0]), 'Explicit retry must use the retained summary');
    completions[1](); await settle();
    assert(host.querySelector('textarea') === null && saved.draft?.body === edited,
      'Accepted edits must close the composer and refresh the saved summary');
    assert(!host.textContent?.includes('The review changed; retry.'), 'Accepted retry must clear the error');
    button('Remove').click(); await settle();
    const remaining = `Thanks; I have two small comments.\n\n\n\n${other.body}\n\nMy own closing note.`;
    assert(requests[2]?.[3] === remaining && requests[2]?.[2] === 5,
      'Remove must save only the selected excerpt removal, retaining manual prose and the other finding');
    completions[2](new Error('Could not save the removal.')); await settle();
    assert(saved.draft?.body === edited && host.textContent?.includes('Could not save the removal.') === true,
      'Failed removal must keep the outgoing summary and show its error');
    button('Remove').click(); await settle();
    completions[3](); await settle();
    assert(saved.draft?.body === remaining && chip() === null && comment() === finding.body,
      'Accepted removal must update the finding publication state');
    button('Add to review').click(); await settle();
    await edit();
    await write('');
    assert(!button('Save').disabled, 'A review summary may be cleared');
    button('Save').click(); await settle();
    assert(requests[4]?.[3] === '', 'Clearing must persist the empty review summary');
    completions[4](); await settle();
    assert(saved.draft?.body === '' && host.querySelector('textarea') === null, 'An empty summary save must complete');
    assert(JSON.stringify(saved.findings) === originalFindings, 'Outgoing edits and removal must never rewrite agent findings');
    button('Add to review').click(); await settle();
    await edit();
    assert(saved.draft !== null, 'The draft must exist');
    const opened = saved.draft.version;
    // Another window adds to the summary after Edit opened; this window's Save must not overwrite it.
    saved = { ...saved, draft: { ...saved.draft, body: `${saved.draft.body}\n\nAnother window's note`, version: opened + 1 } };
    flushSync(() => replaceReview(saved));
    await write('Overwrite attempt');
    button('Save').click(); await settle();
    assert(requests.at(-1)?.[2] === opened, 'Save must use the draft version Edit opened on');
    completions.at(-1)?.(); await settle();
    assert(input().value === 'Overwrite attempt' && host.textContent?.includes('changed in another window') === true
      && saved.draft?.body.endsWith("Another window's note") === true, 'A summary changed elsewhere must conflict instead of being overwritten');
    return [{ name }];
  }
  catch (error) { return [{ name, error: errorMessage(error) }]; }
  finally { dispose(); Object.defineProperty(window, 'bridge', { configurable: true, value: previous }); }
}
