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
import { flushSync } from 'react-dom';
import App from '../../App';
import { forgetCached } from '../../dataCache';
import { assert, button, changeInput, controlTimers, element, settle, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { HOLD_MS } from '../../home/hold';
import { resetFolds } from '../../home/foldState';
import { forgetDecideCard, showDecide } from '../../home/UpFront';
import { REVIEWS, REVIEWS_DONE } from '../route';
import { forgetReminder } from '../useReviews';
import { reviewsBridge, VIEWER } from './reviews';
import '../../index.css';

/** The whole window on these reviews, at one of its pages. */
export function open(hash: string, options?: Parameters<typeof reviewsBridge>[0]) {
  window.localStorage.clear();
  forgetCached('');
  forgetReminder();
  forgetDecideCard();
  resetFolds();
  const backend = reviewsBridge(options);
  window.bridge = backend.bridge;
  window.location.hash = hash;
  const { root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<App />));
  return { ...backend, dispose };
}

const text = (selector: string, root: ParentNode = document) => root.querySelector(selector)?.textContent?.trim() ?? null;
const line = () => document.querySelector<HTMLElement>('.rv-line');
const rows = () => [...document.querySelectorAll<HTMLElement>('.rv-list section[aria-label="Asked you"] .rv-item')];
const row = (title: string) => {
  const found = [...document.querySelectorAll<HTMLElement>('.rv-item')].find(each => text('.rv-item__title', each)?.startsWith(title));
  assert(found !== undefined, `Missing the list's row: ${title}`);
  return found;
};
const notes = () => rows().map(each => [...each.querySelectorAll('.slate-witem-meta')].at(-1)?.textContent ?? '');
const at = (number: number) => window.location.hash.endsWith(`/${number}`) && text('.work-heading .work-head__number') === `#${number}`;
const steps = () => text('.rv-steps > span');
const submit = () => element<HTMLButtonElement>('.pr-review-sheet button.is-primary, .pr-review-sheet__footer .is-primary');
const menu = (label: string) => [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')].find(each => text('.atn-menu__text', each) === label);

async function choose(label: string): Promise<void> {
  element<HTMLButtonElement>('.rv-later').click();
  await until(() => menu(label) !== undefined, `Later does not offer ${label}`);
  menu(label)?.click();
}

/** Submits the review on screen, once the sheet says where it goes on to. */
async function review(verdict: 'Comment' | 'Approve' | 'Request changes', label: string, words = ''): Promise<void> {
  element<HTMLButtonElement>('.submit-review').click();
  await until(() => document.querySelector('.pr-review-choice') !== null, 'The submit sheet did not open');
  const choice = [...document.querySelectorAll<HTMLElement>('.pr-review-choice')].find(each => text('strong', each) === verdict);
  choice?.querySelector('input')?.click();
  if (words !== '') changeInput(element<HTMLTextAreaElement>('[aria-label="Review comment"]'), words);
  await until(() => !submit().disabled, 'The sheet can be submitted');
  assert(submit().textContent === label, `The sheet says its verdict and where it goes on to: ${submit().textContent}`);
  submit().click();
}

async function homeLine() {
  const app = open('#/home');
  try {
    await until(() => line() !== null, 'Home has no line on the reviews');
    const said = [...line()?.querySelectorAll('a, button') ?? []].map(each => (each.querySelector(':scope > span:last-child') ?? each).textContent);
    assert(said.join(' | ') === '4reviews to do | kenji-mori asked yesterday: Stop a sync when the disk is almost full | 3 more | Start reviewing', `Home names how many, and who waits longest for what: ${said.join(' | ')}`);
    assert(document.querySelector('.upfront__tab.is-decide .upfront__tab-count') === null, 'No review is also a card in Decide');
    element<HTMLButtonElement>('.upfront__tab.is-updates').click();
    await until(() => document.querySelector('.upfront__body')?.textContent?.includes('Cache the metadata of small tables') === true, 'What nobody asked about is an update like any other');
    assert(document.querySelector('.upfront__body')?.textContent?.includes('Stop a sync') === false, 'What the line holds is not an update too');
    button('3 more').focus();
    button('3 more').click(); await settle();
    assert(document.activeElement === button('Hide'), 'The button that opened the list keeps the focus');
    const listed = [...document.querySelectorAll<HTMLElement>('.rv-row')];
    assert(listed.length === 4 && listed.every(each => each.getAttribute('href')?.startsWith('#/reviews/')), 'The rest open in place, each a way into the run');
    await until(() => text('.rv-row__marks', listed[1]) === '2/3', 'A second look says how many of the user’s comments were acted on');
    assert(text('.rv-row__marks', listed[0]) === '3' && listed[2].querySelector('[aria-label="Your reviewer is reading it"]') !== null, 'The rows say what is ready and what is being read');
    assert(listed[1].textContent?.includes('leo-brandt') && listed[1].textContent.includes('asked you again on GitHub, after 2 new commits'), 'A row says who asked, and after what');
    window.location.hash = '#/recent'; await settle();
    window.location.hash = '#/home';
    await until(() => document.querySelector('.rv-row') !== null, 'The list stays open when Home comes back');
    button('Hide').focus();
    button('Hide').click(); await settle();
    assert(document.querySelector('.rv-row') === null && line() !== null && document.activeElement === button('3 more'), 'Hide folds it back to its line');
  }
  finally { app.dispose(); }
}

async function wholeRun() {
  const app = open('#/home');
  try {
    await until(() => line() !== null, 'Home has no line on the reviews');
    element<HTMLAnchorElement>('.rv-line .is-all').click();
    await until(() => at(503), `The run starts with the review waiting longest: ${window.location.hash}`);
    assert(document.querySelector('.app-sidebar .rv-list') !== null && document.querySelector('.app-sidebar [data-slot="work-nav"]') === null, 'Its list takes the work list’s place');
    assert(rows().length === 4 && steps() === '1 of 4' && row('Stop a sync').hasAttribute('data-selected'), `The run says where it is: ${steps()}`);
    assert(text('.rv-ask') === 'kenji-mori asked for your review yesterday.', `The page leads with who asked: ${text('.rv-ask')}`);
    await until(() => document.querySelectorAll('.rv-lead .fc').length === 3, 'The reviewer’s comments are there to check');
    assert(text('.rv-lead .private-comments__head > span') === '3 comments ready to check' && document.querySelectorAll('.rv-lead .fc > details[open]').length === 1, 'The first is open, the rest are a row each');
    assert(element('.rv-lead').compareDocumentPosition(element('.pr-description')) === Node.DOCUMENT_POSITION_FOLLOWING, 'What there is to check comes before the description');

    await review('Approve', 'Approve and go to next');
    await until(() => at(4795), 'Submitting goes on to the next review');
    assert(app.calls.some(([name, number, event]) => name === 'submit' && number === 503 && event === 'APPROVE'), 'The review was submitted');
    assert(notes()[0] === 'Approved' && row('Stop a sync').hasAttribute('data-sent') && steps() === '2 of 4', `The one done stays in its place: ${notes().join(' | ')}`);

    // A second look: what became of the user's comments, and only what is new.
    await until(() => document.querySelectorAll('.rv-yours').length === 3, 'The user’s own comments are listed');
    assert(text('.rv-card header') === 'Your 3 comments2 fixed, 1 answered' && document.querySelector('.rv-lead .pr-ai-summary') === null, `It says what became of them: ${text('.rv-card header')}`);
    const [kept, , asked] = [...document.querySelectorAll<HTMLElement>('.rv-yours')];
    assert(text('small', kept) === 'Fixed in 4f1a2b9 Keep the old method as deprecated', `It names the commit an answer names: ${text('small', kept)}`);
    button('Reply', asked).click(); await settle();
    assert(asked.querySelector('.rv-yours__thread textarea') !== null, 'Reply opens the thread with its box');
    button('Resolve', asked).click();
    await until(() => asked.querySelector('.rv-yours__do') === null, 'A resolved comment has nothing left to do');
    assert(app.calls.some(call => call.join() === 'resolve,4795,4730,true'), 'The thread is resolved on the host');
    await until(() => document.querySelectorAll('.rv-new').length === 2, 'Only what is new shows');
    button('Show in Changes').click();
    await until(() => document.querySelector('.pull-detail__view[aria-selected="true"]')?.getAttribute('aria-label') === 'Changes', 'Changes opens');
    assert(app.calls.filter(([name]) => name === 'diff').every(call => call.join() === 'diff,4795,1a2b3c4d5e6f7a8b9c0d,8c7d6e5f4a3b2c1d0e9f'), 'On the new commits alone');

    await choose('Tomorrow');
    await until(() => at(1204), 'Setting one aside goes on too');
    assert(notes()[1] === 'Left for later' && app.calls.some(call => call.join() === 'hold,pr:northwind/query-engine#4795,tomorrow'), 'It is held, and says so');
    assert(text('.rv-lead .rv-note') === 'Your reviewer is still reading this one. You can start without it.', `It says the reviewer is not done: ${text('.rv-lead .rv-note')}`);
    await choose('Dismiss');
    await until(() => at(9951) && notes()[2] === 'Dismissed', 'Dismiss goes on as well');
    button('Previous review').click();
    await until(() => at(1204) && document.querySelector('.rv-later') === null, 'One can go back to a review that is done with');
    button('Next review').click();
    await until(() => at(9951), 'And on again');

    app.ask(503);
    await review('Comment', 'Post review and finish', 'Reads well.');
    await until(() => window.location.hash === REVIEWS_DONE, 'The last one ends the run');
    await until(() => text('.rv-end h1') === 'One review still waits for you' && notes()[0] === 'Asked again just now', `One asked for again meanwhile still waits: ${text('.rv-end')} ${notes().join(' | ')}`);
    button('Go on reviewing').click();
    await until(() => at(503), 'And the run goes on with it');
    await review('Approve', 'Approve and finish');
    await until(() => text('.rv-end h1') === '2 sent, 1 left for later', `The end says what was done: ${text('.rv-end')}`);
    assert(text('.rv-end p') === '1 approved, 1 commented on, 1 left for later, 1 dismissed.', `With a count of each: ${text('.rv-end p')}`);

    // What nobody asked about stays folded until the user wants it.
    assert(document.querySelector('.rv-list section[aria-label="Nobody asked"] ul') === null, 'They are not shown unasked');
    button('Show them').click(); await settle();
    const reasons = [...document.querySelectorAll('.rv-list section[aria-label="Nobody asked"] .slate-witem-repo')].map(each => each.lastChild?.textContent);
    assert(reasons.join(' | ') === '3 commits after your review | 1 commit after your review | Rebased, same change | Asked your team, not you', `Each says why it is there: ${reasons.join(' | ')}`);
    row('Cache the metadata').querySelector('button')?.click();
    await until(() => at(9933), 'One opens on the same page');
    assert(text('.rv-banner > span') === 'ana-silva pushed 3 commits after your review, and did not ask you to look again.' && steps() === null, `It says nobody asked: ${text('.rv-banner')}`);
    button('Tell me next time').click();
    await until(() => text('.rv-banner__told') === 'You will be told', 'The user is told about its next commits');
    assert(app.calls.some(call => call.join() === 'follow,9933,true'), 'It follows the pull request');
    await review('Comment', 'Post review', 'Thanks.');
    await until(() => document.querySelector('.rv-banner') === null && [...document.querySelectorAll('.rv-item')].every(each => each.textContent?.includes('Cache the metadata') !== true), 'Reviewed, it leaves the list');
    const routes = new Set(app.calls.filter(([name, number]) => name === 'read' && number === 9933).map(call => call[2]));
    assert(at(9933) && [...routes].join() === 'ws-lakehouse', `Its page stays as it was: ${[...routes].join()}`);

    button('Stop reviewing').click();
    await until(() => window.location.hash === '#/home' && document.querySelector('.app-sidebar [data-slot="work-nav"]') !== null, 'Stopping goes back to Home and its work list');
    await until(() => document.querySelector('.upfront') !== null && line() === null, 'With no review left, Home has no line');
  }
  finally { app.dispose(); }
}

async function readsAhead() {
  const timers = controlTimers(3_000);
  const app = open(REVIEWS, { reading: false });
  const asked = () => app.calls.filter(([name]) => name === 'prepare' || name === 'stop').map(call => call.join()).join(' ');
  try {
    await until(() => at(503), 'The run did not start');
    await settle();
    assert(asked() === '', 'Stepping past a review starts nothing');
    timers.tick();
    await until(() => asked() === 'prepare,4795', `The reviewer reads the next one, since this one is ready: ${asked()}`);
    await settle(); timers.tick(); await settle();
    assert(asked() === 'prepare,4795', 'It reads one at a time');
    await until(() => app.calls.some(call => call.join() === 'quiet,task-4795'), 'The run shows what it ends with, so no alert does');

    button('Next review').click();
    await until(() => at(4795), 'The run did not go on');
    await review('Approve', 'Approve and go to next');
    await until(() => at(1204) && asked() === 'prepare,4795 stop,review-4795', `Done with one, the user needs no more reading there: ${asked()}`);
    // It has stopped once the running tasks say so, and only then can the next one start.
    await until(() => { timers.tick(); return asked().endsWith('prepare,1204'); }, `So the reviewer goes on to the one on screen: ${asked()}`);
    await choose('Tomorrow');
    await until(() => at(9951), 'Setting one aside goes on');
    assert(asked() === 'prepare,4795 stop,review-4795 prepare,1204', 'One set aside is still read, for when it comes back');
  }
  finally { app.dispose(); timers.restore(); }
}

async function lateRequest() {
  const clock = Date.now;
  let now = clock();
  const timers = controlTimers(HOLD_MS);
  const app = open('#/home', { late: true });
  const card = () => element('.upfront-pick.is-request');
  try {
    await until(() => document.querySelector('.decision-box') !== null, 'A request two days old comes back to Decide');
    assert(line()?.textContent?.startsWith('3reviews to do') === true, `The line leaves it out: ${line()?.textContent}`);
    assert(card().textContent?.includes('kenji-mori still waits for your review. Do it now?') === true && card().textContent?.includes('3 comments are ready for you to check.') === true, 'It asks plainly, and says what is ready');
    button('Review now', card()).click();
    await until(() => at(503), 'Review now opens it in the run');
    window.location.hash = '#/home';
    await until(() => document.querySelector('.decision-box') !== null, 'It still waits in Decide');

    button('I can’t review it', card()).click(); await settle();
    const words = element<HTMLTextAreaElement>('.answer-field textarea', card());
    assert(words.value === 'I can’t get to this one soon. Please don’t wait for me.' && card().textContent?.includes(`as ${VIEWER}, and takes you off its reviewers`) === true, 'The words are there to change, and it says where they go');
    changeInput(words, 'Please ask someone else.'); await settle();
    Date.now = () => now;
    button('Tell kenji-mori', card()).click(); await settle();
    assert(app.calls.every(([name]) => name !== 'comment'), 'Nothing is posted while Undo waits');
    // Leaving Home meanwhile, as to start on the other reviews, takes nothing back.
    window.location.hash = '#/recent';
    await until(() => document.querySelector('.upfront') === null, 'Home is still there');
    now += HOLD_MS; timers.tick();
    await until(() => app.calls.some(([name]) => name === 'clear'), 'It is done with once posted');
    assert(app.calls.filter(([name]) => ['comment', 'reviewer', 'dismiss', 'clear'].includes(name)).map(call => call.join()).join(' ')
      === `comment,503,Please ask someone else. reviewer,503,${VIEWER},false dismiss,pr:harbor/mirror#503 clear,review-result:503`,
      `The words are posted, the user is no reviewer any more, and what their reviewer found there goes too: ${JSON.stringify(app.calls)}`);
  }
  finally { Date.now = clock; app.dispose(); timers.restore(); }
}

async function alertOpensRun() {
  const app = open('#/home');
  try {
    await until(() => line() !== null, 'Home has no line on the reviews');
    showDecide('review-result:503');
    await until(() => at(503) && steps() === '1 of 4', 'An alert that a review is ready opens it in the run');
    // With the list hidden the run goes on by its own buttons.
    element<HTMLButtonElement>('.work-toggle').click(); await settle();
    assert(document.querySelector('.rv-list') === null, 'The list hides with the column');
    button('Next review').click();
    await until(() => at(4795) && steps() === '2 of 4', 'The page’s own buttons still go through the run');
    window.history.back();
    await until(() => at(503), 'Back goes to the review before');
  }
  finally { app.dispose(); }
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const scenarios = { homeLine, wholeRun, readsAhead, lateRequest, alertOpensRun };
  const results: { name: string; error?: string }[] = [];
  for (const [name, scenario] of Object.entries(scenarios)) {
    try { await scenario(); results.push({ name }); }
    catch (cause) { results.push({ name, error: cause instanceof Error ? cause.message : String(cause) }); }
  }
  return results;
}
