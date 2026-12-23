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
import { expect, it } from 'vitest';
import { cpuTime } from '../fixtures/cpuTime';
import { chatLinks } from './links';

const shown = (text: string) => chatLinks(text).map(link => link.kind === 'page' ? [link.title, link.where] : [link.key, link.reference.number]);
const REPO = 'https://github.com/owner/repo';

it('finds each form of a GitHub link', () => {
  expect(shown(`${REPO}/pull/12, ${REPO}/issues/13#issuecomment-5 and Other-Org/some.repo#14.`)).toEqual([['owner/repo#12', 12], ['owner/repo#13', 13], ['other-org/some.repo#14', 14]]);
  expect(shown(`${REPO}/pull/12/files ${REPO}/pull/15/checks?check_run_id=1`)).toEqual([['owner/repo#12', 12], ['owner/repo#15', 15]]);
  expect(chatLinks(`${REPO}/pull/12#discussion_r99`)).toEqual([{ kind: 'comment', key: 'comment:99', href: `${REPO}/pull/12#discussion_r99`, comment: 99,
    reference: { kind: 'pull', owner: 'owner', repo: 'repo', number: 12, href: `${REPO}/pull/12` } }]);
  expect(shown(`${REPO}/pull/12/files#r99 ${REPO}/pull/12/changes#r98`)).toEqual([['comment:99', 12], ['comment:98', 12]]);
  const sha = '3f2a91c0'.repeat(5);
  expect(shown(`${REPO}/commit/${sha} ${REPO}/pull/12/commits/${sha}`)).toEqual([['Commit 3f2a91c', 'owner/repo'], ['Commit 3f2a91c', 'owner/repo']]);
  expect(shown(`${REPO}/blob/${sha}/src/retry.ts#L40-L48 ${REPO}/blob/main/README.md`)).toEqual([['retry.ts:40–48', 'owner/repo'], ['README.md', 'owner/repo']]);
});

it('leaves out code, repeats, and what only looks like a link', () => {
  expect(shown(`See [the fix](${REPO}/pull/12), **${REPO}/pull/12** and owner/repo#12`)).toEqual([['owner/repo#12', 12]]);
  expect(shown(`\`owner/repo#1\` and \`\`${REPO}/pull/2\`\`\n\`\`\`ts\n${REPO}/pull/3\n\`\`\`\nowner/repo#4`)).toEqual([['owner/repo#4', 4]]);
  expect(shown(`\`\`\`\n${REPO}/pull/3`)).toEqual([]);
  expect(shown('#12, a/b/c#1, owner/repo#0, owner/repo#12a, https://, https://%')).toEqual([]);
  expect(shown('https://example.com/ https://www.example.com/a/retry?x=1')).toEqual([['example.com', 'example.com'], ['a/retry', 'example.com']]);
});

it('reads a text made to be slow at once', () => {
  // Every row of ticks is longer than the last, so none has its end.
  const ticks = Array.from({ length: 250 }, (_, length) => '`'.repeat(length + 1)).join('a');
  expect(cpuTime(() => expect(shown(ticks)).toEqual([]))).toBeLessThan(100);
});
