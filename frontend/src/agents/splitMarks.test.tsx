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
import { SplitMarksRow } from './LinkedWorkspaceWork';
import { pullSplitMarks, taskSplitMarks } from './splitMarks';
import { split } from './fixtures/splitLink';


describe('a split as other pages name it', () => {
  it('says what a pull request waits on and which one its merge unblocks, only while the task waits', () => {
    expect(pullSplitMarks([split], 'Owner/Repository', 812)).toEqual([{ kind: 'waits-on', text: 'Waits on #915', pull: { repo: 'owner/repository', number: 915 } }]);
    expect(pullSplitMarks([split], 'owner/repository', 915)).toEqual([{ kind: 'unblocks', text: 'Unblocks #812', pull: { repo: 'owner/repository', number: 812 } }]);
    expect(pullSplitMarks([{ ...split, pullRequest: null }], 'owner/repository', 812)[0].text).toBe('Waits on Fix time-zone parsing');
    expect(pullSplitMarks([{ ...split, waiting: false, waitEnd: 'MERGED' }], 'owner/repository', 812)).toEqual([]);
    expect(pullSplitMarks([{ ...split, kind: 'FORK' }], 'owner/repository', 812)).toEqual([]);
    expect(pullSplitMarks([split], 'owner/other', 812)).toEqual([]);
  });

  it('says where a task was split from and what it waits on', () => {
    expect(taskSplitMarks([split], 'fix').map(mark => mark.text)).toEqual(['Split from Add date filters to export']);
    expect(taskSplitMarks([split], 'parent').map(mark => mark.text)).toEqual(['Waits on Fix time-zone parsing (#915)']);
    expect(taskSplitMarks([{ ...split, state: 'SUGGESTED', targetTaskId: null }], 'parent')).toEqual([]);
  });

  it('draws the pull request it points at as a link, and what happens on the merge', () => {
    const html = renderToStaticMarkup(<SplitMarksRow marks={pullSplitMarks([split], 'owner/repository', 812)} />);
    expect(html).toContain('Waits on <button type="button" class="pr-split__pull" title="Open #915 · Esc returns">#915</button>');
    expect(html).toContain('continues when it merges');
    expect(renderToStaticMarkup(<SplitMarksRow marks={[]} />)).toBe('');
  });
});
