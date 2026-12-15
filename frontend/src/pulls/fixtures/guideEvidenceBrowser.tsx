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
import { assert, button, changeInput, element, runScenarios, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import type { InlineReviewCommentDto } from '../../types';
import GuideEvidence from '../guide/GuideEvidence';
import { PullRequestWorkspaceProvider } from '../PullRequestWorkspace';

const source = { id: 's1', path: 'src/limit.ts', kind: 'code', startLine: 7, endLine: 9, excerpt: 'if (value < limit) {\n  return value;\n}' };
const head = 'a'.repeat(40);

export async function run() {
  const { host, root, dispose } = createFixtureRoot();
  const drafts: InlineReviewCommentDto[] = [];
  const asked: string[] = [];
  let fail = false;
  function render(options: { source?: typeof source; key?: string; head?: string; stale?: boolean; multiLine?: boolean; selectedLine?: number } = {}) {
    flushSync(() => root.render(
      <PullRequestWorkspaceProvider capabilities={{
        requestChanges: true, multiLineComments: options.multiLine ?? true, forkWorkflows: false, issueChildren: false, commitAvatars: false,
      }}>
        <GuideEvidence draftKey={options.key ?? 'one'} head={options.head ?? head} source={options.source ?? source} selectedLine={options.selectedLine}
          onAsk={(id, line) => asked.push(id + '/' + line)}
          onGuideDraft={options.stale ? undefined : async change => {
            if (fail) throw new Error('Refresh the pull request.');
            assert(change.kind === 'add', 'Only add pending comments');
            drafts.push(change.comment);
          }} />
      </PullRequestWorkspaceProvider>));
  }
  const click = (label: string, shiftKey = false) => flushSync(() => {
    button(label, host).dispatchEvent(new MouseEvent('click', { bubbles: true, shiftKey }));
  });
  const input = () => element<HTMLTextAreaElement>('textarea', host);
  const type = (body: string) => flushSync(() => changeInput(input(), body));
  try {
    return await runScenarios([
      ['a question can become a separately authored review of the selected range', async () => {
        render();
        click('Ask about line 9');
        assert(asked.join() === 's1/9', 'Missing line question');
        render({ selectedLine: 9 });
        click('Draft comment');
        assert(input().value === '' && button('Save private draft').disabled, 'Private notes must not prefill review text');
        click('Select line 8', true);
        type('  Should an equal value also pass?  ');
        assert(host.querySelectorAll('[aria-pressed=true]').length === 2 && asked.length === 1 && drafts.length === 0, 'Range selection had side effects');
        click('Save private draft');
        await until(() => !!host.querySelector('[role=status]'), 'No save confirmation');
        const [item] = drafts;
        assert(item.path === source.path && item.side === 'RIGHT' && item.startSide === 'RIGHT' && item.line === 9 && item.startLine === 8, 'Wrong range');
        assert(item.commitId === head && item.body === 'Should an equal value also pass?', 'Wrong head or text');
        assert(item.codeLines?.length === 2 && item.codeLines[0].text === '  return value;' && item.codeLines[1].lineNumber === 9, 'Wrong evidence');
      }],
      ['removed lines stay on the left and honor single-line hosting', async () => {
        render({ source: { ...source, kind: 'removed' }, multiLine: false });
        click('Draft comment');
        type('Did we intend to drop this?');
        assert(button('Save private draft').disabled, 'Cannot save without a line');
        click('Select line 7');
        click('Select line 9', true);
        click('Save private draft');
        await until(() => !!host.querySelector('[role=status]'), 'Draft not saved');
        const item = drafts.at(-1);
        assert(item?.side === 'LEFT' && item.startSide === null && item.line === 9 && item.startLine === null, 'Wrong removal range');
        assert(item.commitId === head && item.codeLines?.[0].prefix === '-', 'Wrong removal context');
      }],
      ['a failed save retains unsent text scoped to the PR and revision', async () => {
        fail = true;
        render({ selectedLine: 7 });
        click('Draft comment');
        type('Check the boundary');
        click('Save private draft');
        await until(() => !!host.querySelector('[role=alert]'), 'No error shown');
        for (const scope of [{ key: 'two' }, { head: 'b'.repeat(40) }]) {
          render(scope);
          click('Draft comment');
          assert(input().value === '', 'Another review saw unsent text');
        }
        render();
        click('Resume draft');
        assert(input().value === 'Check the boundary' && !button('Save private draft').disabled, 'Could not restore draft');
      }],
      ['description, stale or malformed evidence never offers placement', () => {
        for (const options of [{ source: { ...source, kind: 'description' } }, { stale: true }, { head: '' }, { source: { ...source, endLine: 10 } }]) {
          render(options);
          assert(!host.querySelector('textarea') && !host.textContent?.includes('draft') && !host.textContent?.includes('Draft comment'), 'Invalid placement offered');
          button('Ask about line 7');
        }
      }],
    ]);
  }
  finally { dispose(); }
}
