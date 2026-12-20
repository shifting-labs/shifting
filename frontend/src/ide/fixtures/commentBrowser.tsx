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
import { createRoot } from 'react-dom/client';
import { flushSync } from 'react-dom';
import ReviewComments from '../ReviewComments';
import { reviewCommentCards, type ReviewCommentTarget } from '../reviewCommentModel';
import { reviewFixture } from '../../pulls/agent-review/fixtures/review';
import { pr } from '../../pulls/fixtures/pullRequest';
import { assert, settle, element } from '../../fixtures/harness';
import '../../css/base.css';
import '../../css/pulls.css';
import '../../css/agent-review.css';
import '../workbench.css';

export async function run() {
  const host = document.createElement('main'); host.className = 'ide-workbench'; document.body.append(host);
  const root = createRoot(host);
  const review = reviewFixture();
  const pendingPath = 'src/Other.java';
  const draftItem = { id: 'other', source: 'MANUAL', path: pendingPath, side: 'RIGHT', startSide: 'RIGHT', startLine: 4, line: 5, commitId: 'head',
    body: 'Please check the **fallback** path with `fallback()`.\n\n```java\nfallback();\n```',
    codeLines: [{ lineNumber: 4, prefix: ' ', text: 'if (empty) {' }, { lineNumber: 5, prefix: '+', text: '    fallback();' }] } as const;
  const cards = reviewCommentCards({ review, comments: {
    repo: review.repo, number: review.number, canReview: true, viewer: null, askAgent: false, openFinding: false,
    pending: [{ ...draftItem, draftItemId: draftItem.id, codeLines: [...draftItem.codeLines] }],
    threads: { pr: pr({ repo: review.repo, number: review.number }), unavailable: false, activities: [] }, localReview: { threads: [] },
  } });
  const source = cards[0];
  cards.push({ ...source, id: 'resolved', kind: 'Posted', resolved: true });
  let selectedPath: string | null = source.path;
  let closed = false, failed = false, composed = false;
  const jumps: ReviewCommentTarget[] = [];
  const render = () => flushSync(() => root.render(<div className="ide-code-row">
    <section className="ide-editor" style={{ padding: 20 }}><strong>Tears of time</strong><p>Select a review card to open its code.</p></section>
    <ReviewComments cards={cards} selectedPath={selectedPath} repository="owner/repo" unavailable={false}
      onJump={async target => { if (failed) throw new Error('File no longer exists'); jumps.push(target); }}
      onComment={() => { composed = true; }} onClose={() => { closed = true; }} />
  </div>));
  const click = async (selector: string) => {
    const button = element<HTMLButtonElement>(selector, host, `Missing ${selector}`);
    flushSync(() => button.click()); await settle();
  };
  const count = () => host.querySelectorAll('[data-comment-id]').length;
  render(); await settle();
  assert(count() === cards.length, 'All shows every review card');
  assert(host.textContent?.includes(source.messages[0].body.split('`')[0]), 'Card contents are readable before navigation');
  const pending = element<HTMLDetailsElement>('[data-comment-id="pending:other"]', host, 'Pending card is present');
  assert(pending.classList.contains('pr-inline-thread'), 'A pending code comment uses the timeline review thread style');
  const title = element<HTMLElement>('summary .lrc__title.is-path', pending, 'Pending card has the standard path heading');
  assert(title.title === pendingPath && title.querySelector('code')?.textContent === `${pendingPath.split('/').at(-1)}:4–5`,
    `A pending comment uses the timeline heading, with the full path in its tooltip: ${title.textContent}`);
  const excerpt = [...pending.querySelectorAll('table.is-excerpt tr')].map(row =>
    [row.className, row.querySelector('.is-line')?.textContent, row.querySelector('.is-source code')?.textContent]);
  assert(selectedPath !== pendingPath && JSON.stringify(excerpt) === JSON.stringify([['is-context', '4', 'if (empty) {'], ['is-add', '5', '    fallback();']]),
    'The sidebar displays the saved numbered diff in another file before navigation');
  const codeSize = getComputedStyle(element<HTMLElement>('.markdown-body pre code', host, 'Card contains code')).fontSize;
  for (const headerText of host.querySelectorAll<HTMLElement>('.lrc__head, .lrc__title, .lrc__chip, .lrc__badge, .lrc__resolved')) {
    assert(getComputedStyle(headerText).fontSize === codeSize, 'Every card header label matches the code font size');
  }
  const resolved = element<HTMLDetailsElement>('[data-comment-id="resolved"]', host, 'Resolved card is present');
  assert(!resolved.open, 'Resolved cards start folded');
  assert(pending.open, 'Unresolved cards start expanded');
  await click('[data-comment-id="resolved"] summary');
  assert(resolved.open, 'Resolved cards can still be expanded');
  render(); await settle();
  assert(resolved.open, 'Refreshing the sidebar preserves a manually expanded card');
  await click('[data-comment-id="resolved"] summary');
  await click('[role="tab"]:nth-child(2)');
  assert(count() === cards.filter(card => card.path === selectedPath).length, 'This file only shows selected-file cards');
  selectedPath = pendingPath; render(); await settle();
  assert(count() === 1 && host.querySelector('[data-comment-id="pending:other"] strong')?.textContent === 'You', 'The file filter follows active-file changes');
  for (const selector of ['.lrc__title', '.lrc-message__head strong', '.markdown-body p', '.markdown-body p code', '.ide-comments__jump']) {
    assert(getComputedStyle(element<HTMLElement>(selector, host, `Missing ${selector}`)).fontSize === codeSize, 'Card text matches its code font size');
  }
  await click('.ide-comments__jump');
  assert(jumps.length === 1 && jumps[0].path === selectedPath && jumps[0].start === 4 && jumps[0].end === 5 && jumps[0].revision === 'head',
    'Card navigation retains its own saved path, range and revision');
  failed = true; await click('.ide-comments__jump');
  assert(host.querySelector('[role="alert"]')?.textContent === 'File no longer exists', 'Navigation errors are visible and leave cards available');
  await click('.ide-comments__compose'); assert(composed, 'Commenting on the selected lines remains available');
  selectedPath = 'empty.java'; render(); await settle();
  assert(count() === 0 && host.textContent?.includes('No review comments in this file.'), 'Files without comments have an empty state');
  selectedPath = null; render(); await settle();
  assert(host.textContent?.includes('Select a file'), 'No editor selection has a useful empty state');
  const tab = element<HTMLButtonElement>('[role="tab"][aria-selected="true"]', host, 'A tab is selected');
  tab.focus(); flushSync(() => tab.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }))); await settle();
  assert(count() === cards.length && document.activeElement?.getAttribute('aria-selected') === 'true', 'Arrow keys select and focus the other tab');
  const panel = element<HTMLElementTagNameMap['aside']>('aside', host, 'Panel is visible');
  panel.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); assert(closed, 'Escape closes the comment panel');
  const list = element<HTMLElement>('.ide-comments__list', host, 'Cards have a scrollable list');
  assert(list.scrollHeight > list.clientHeight && getComputedStyle(list).overflowY === 'auto', 'Long review lists scroll inside the panel');
  assert(list.getBoundingClientRect().right <= window.innerWidth, 'Cards stay within the editor viewport');
  failed = false; await click('.ide-comments__jump');
  host.classList.add('is-dark'); document.documentElement.style.colorScheme = 'dark'; await settle();
  return true;
}
