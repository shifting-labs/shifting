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

import { createFixtureRoot } from '../../fixtures/reactFixture';
import { flushSync } from 'react-dom';
import type { Bridge, PullRequestConflictsDto } from '../../types';
import { element as fixtureElement, assert, settle } from '../../fixtures/harness';
import MergeBox from '../MergeBox';
import { prDetail } from './pullRequest';
import { remotePullRequest } from '../PullsScreen';
import '../../css/base.css';
import '../../css/pulls.css';

export async function run(): Promise<string> {
  const originalBridge = window.bridge;
  const calls: { repo: string; number: number; response: ReturnType<typeof Promise.withResolvers<PullRequestConflictsDto>> }[] = [];
  const bridge = {
    fetchPrConflicts: (repo, number) => {
      const response = Promise.withResolvers<PullRequestConflictsDto>();
      calls.push({ repo, number, response });
      return response.promise;
    },
    fetchMergeMode: async () => ({ mergeQueue: true }),
  } satisfies Pick<Bridge, 'fetchPrConflicts' | 'fetchMergeMode'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '360px';
  const detail = (number: number) => prDetail({ repo: 'owner/repo', number, viewerCanWrite: true, mergeable: false, mergeableState: 'dirty', baseRef: 'release/next' });
  const render = (number: number) => flushSync(() => root.render(<MergeBox key={number} pr={remotePullRequest(detail(number), 'bob')} detail={detail(number)}
    onRefresh={async () => {}} onDetailUpdate={() => {}} />));
  const reply = (files: string[]): PullRequestConflictsDto => ({ baseRef: 'release/next', files });
  const paths = () => [...host.querySelectorAll<HTMLElement>('.merge-box__file')].map(node => node.title);
  try {
    render(7);
    await settle();
    assert(calls.length === 1 && calls[0].repo === 'owner/repo' && calls[0].number === 7, 'Reads only the selected PR');
    assert(host.textContent?.includes('Checking…') === true, 'Shows a loading state');
    assert(host.textContent?.includes('Resolve conflicts first') === true, 'Conflicts block the merge and say why');
    const names = ['src/目录/' + 'long-name-'.repeat(18) + '.ts', 'file with spaces\nand newline.txt', '<img src=x onerror=alert(1)>.txt'];
    calls[0].response.resolve(reply(names));
    await settle();
    assert(JSON.stringify(paths()) === JSON.stringify(names), 'Keeps conflict paths as plain text, the full path on hover');
    assert(!host.querySelector('img'), 'File names cannot inject markup');
    assert(host.textContent?.includes('3 files') === true, 'Shows the count');
    assert(fixtureElement<HTMLElement>('.merge-box', host).scrollWidth <= 360, 'Long paths shrink with an ellipsis in a narrow panel');
    render(8);
    await settle();
    calls[1].response.reject(new Error('Watch repository to list conflicted files'));
    await settle();
    assert(host.textContent?.includes('Watch repository to list conflicted files') === true, 'Explains unavailable local code');
    [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Retry')?.click();
    await settle();
    assert(Number(calls.length) === 3 && calls[2].number === 8, 'Retry reads the files again');
    return 'Conflict files stay plain, narrow and retryable';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}
