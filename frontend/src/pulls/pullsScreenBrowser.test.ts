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
import { afterAll, beforeAll, expect, it } from 'vitest';
import { buildBrowserFixture, deadline } from '../fixtures/browserFixture';

let fixture: Awaited<ReturnType<typeof buildBrowserFixture>>;
beforeAll(async () => {
  fixture = await buildBrowserFixture({
    prefix: 'shifting-pullsScreen-', entry: 'src/pulls/fixtures/pullsScreenBrowser.tsx', global: 'PullScreenTests', styles: true,
  });
}, deadline(30_000));
afterAll(() => fixture?.dispose());

it.each([
  ['preserves review sheet focus, dismissal, and in-flight guards',
    'runActionSheetDismissal()', 'preserves dismissal and busy behavior', {}],
  ['shows merge queue removal details behind Merge, and check logs and reruns beside the page, at 360px',
    'runMergeQueueRemoval()', 'opens exact failed jobs', { width: 1280, height: 800 }],
  ['schedules and cancels a merge while CI runs, and confirms a direct merge',
    'runMergeWhenReady()', 'direct merge asks first', {}],
  ['opens distinct development and review tasks and finishes creation after leaving the PR',
    'runAssignedPrActions()', 'Open distinct development and review task conversations', {}],
  ['starts or reuses the development task to fix a review comment',
    'runFixComments()', 'Fix starts or reuses the development task', { width: 1250, height: 850 }],
  ['starts a review of only the chosen commits',
    'runStartChosenCommits()', 'Start review covers the chosen commits', {}],
  ['names the Epic of a PR beside its page',
    'runPullRequestEpic()', 'Name the Epic of a PR beside its page', {}],
  ['allows watched PRs to open Tears of time before a review or task exists',
    'runMainScreen(false, true)', 'Watched PRs offer exploration', {}],
  ['keeps an even gap around the reactions of comments and review threads',
    'runReactionSpacing()', 'an even gap above and below', { width: 1000, height: 800 }],
  ['edits PR titles with cancellation, validation, retry, and selection isolation',
    'runTitleEdit()', 'Inline title edits', { width: 650, height: 700 }],
  ['keeps a short page where it was scrolled when the header beside a task folds',
    'runHeaderFold()', 'keeps its place', { width: 650, height: 700 }],
  ['retains staged comments when reselecting a PR and acknowledges it when leaving zoom',
    'runMainScreen()', 'Main PR page', { width: 1000, height: 620 }],
  ['follows the review on Changes when a review opens over the task list',
    'runOverlayChangesStream()', 'follows its review on Changes', { width: 1250, height: 850 }],
  ['looks up exact PR numbers and shows newly discovered PRs without repeating list reads',
    'runListSearch()', 'newly discovered PRs', {}],
  ['has the Assistant bar rest as its mark over a narrow details pane and leaves a wide one room for it',
    'runAskBarRoom()', 'makes room for the Assistant', { width: 1450, height: 800 }],
  ['keeps the list CI badge in sync with full detail refreshes',
    'runCheckStatusSync()', 'List and detail check status stay in sync across full refreshes', {}],
] as const)('%s', async (_name, scenario, expected, viewport) => {
  const result = await fixture.run<string>({
    ...viewport,
    body: `const results = await window.webContents.executeJavaScript('PullScreenTests.${scenario}');`,
  });
  expect(result).toContain(expected);
}, deadline(30_000));

it('edits and previews description drafts, including in a narrow pane', async () => {
  const writes = await fixture.run<number[]>({
    width: 1280, height: 900,
    body: `const edited = await window.webContents.executeJavaScript('PullScreenTests.runDescriptionEdit("editing")');
      window.setContentSize(650, 700);
      await untilWidth(650);
      const narrow = await window.webContents.executeJavaScript('PullScreenTests.runDescriptionEdit("layout")');
      const results = [edited, narrow];`,
  });
  expect(writes).toEqual([2, 0]);
}, deadline(30_000));

it('defaults linked reviews and reviews of a published task to PR, other local reviews to Changes, keeping Summary independent', async () => {
  const results = await fixture.run<string[]>({
    width: 1450, height: 950,
    body: `const results = await window.webContents.executeJavaScript('(async () => [await PullScreenTests.runReviewWorkspace(), await PullScreenTests.runReviewWorkspace(true), await PullScreenTests.runReviewWorkspace(true, true), await PullScreenTests.runOpenReviewWorkspaceStream()])()');`,
  });
  expect(results).toHaveLength(4);
}, deadline(30_000));

it.each(['full', 'status'])('recovers a missing diff after a %s detail refresh with an unchanged revision', async kind => {
  const result = await fixture.run<string>({
    body: `const results = await window.webContents.executeJavaScript('PullScreenTests.runMainScreen(false, false, "${kind}")');`,
  });
  expect(result).toBe('Missing diffs recover after detail refresh without losing successful snapshots');
}, deadline(30_000));

it.each(['sync', 'attention'])('finishes initial PR loading when %s supersedes it and ignores stale workspace responses', async trigger => {
  const result = await fixture.run<string>({
    body: `const results = await window.webContents.executeJavaScript('PullScreenTests.runListLoadingRace("${trigger}")');`,
  });
  expect(result).toBe('Latest list reads finish loading, recover from failure and isolate workspaces');
}, deadline(30_000));

it('hosts a task’s or a review’s private threads on the pull-request page for other people’s comments', async () => {
  const results = await fixture.run<string[]>({
    width: 1250, height: 850,
    body: `const results = await window.webContents.executeJavaScript('(async () => [await PullScreenTests.runPrivateThreads(), await PullScreenTests.runPrivateThreads("review")])()');`,
  });
  expect(results).toHaveLength(2);
}, deadline(30_000));

it.each([false, true])('retains Ask history after a development task and local review are created (task panel: %s)', async taskPanel => {
  const results = await fixture.run<string[]>({
    width: 1250, height: 850,
    body: `const results = await window.webContents.executeJavaScript('(async () => [await PullScreenTests.runPrivateThreads("history", ${taskPanel}), await PullScreenTests.runPrivateThreads("closed-history", ${taskPanel})])()');`,
  });
  expect(results).toEqual([
    'The pull-request page restores earlier Ask history and follows up through its original review',
    taskPanel ? 'The pull-request page retains closed review history read-only'
      : 'The pull-request page keeps a closed review’s answers, and asks the task’s agent next',
  ]);
}, deadline(30_000));

it('prepares comment context on send, preserves setup drafts and isolates late results', async () => {
  const results = await fixture.run<string[]>({
    width: 1250, height: 850,
    body: `const results = await window.webContents.executeJavaScript('(async () => { const results = []; for (const mode of ["ready", "failure", "model", "workspace", "switch"]) results.push(await PullScreenTests.runPreparePrivateThreads(mode)); return results; })()');`,
  });
  expect(results).toHaveLength(5);
}, deadline(30_000));

it.each([
  ['loads, retries and isolates check logs', 'runCheckLogs', 'Open failed CI in the browser, load and retry inline logs, and discard stale attempts'],
  ['publishes review drafts and preserves failed submissions', 'runReviewSheet', 'Submit review sends every review through the draft and keeps text with an unknown outcome as sent'],
  ['retains selected PRs and loaded rows across refreshes', 'runSelectionStability', 'Refresh and sync keep a pull request opened from a later page or a link'],
])('%s', async (_name, scenario, expected) => {
  const result = await fixture.run<string>({
    body: `window.webContents.debugger.attach('1.3');
      await window.webContents.debugger.sendCommand('Emulation.setFocusEmulationEnabled', { enabled: true });
      const results = await window.webContents.executeJavaScript('PullScreenTests.${scenario}()');`,
  });
  expect(result).toBe(expected);
}, deadline(30_000));
