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
import { AppearancePage } from './PersonalPages';

describe('Appearance', () => {
  it('offers the sidebar row styles as previews, full by default', () => {
    const html = renderToStaticMarkup(<AppearancePage preferences={{ taskRetentionDays: 30, recentRetentionDays: 14, prWarmCount: 10, autoMergeDelayMinutes: 5, focusWindowDays: 2, theme: 'SYSTEM' }}
      error={null} onChange={() => {}} />);
    expect(html).toContain('role="radiogroup" aria-label="Sidebar rows"');
    expect(html.match(/class="task-preview"/g)).toHaveLength(3);
    expect(html).toMatch(/role="radio" aria-checked="true" class="setw-rowstyle is-current">.*?Full<\/span><\/button>/);
    expect(html).toMatch(/role="radio" aria-checked="false" class="setw-rowstyle">.*?Single line<\/span><\/button>/);
    expect(html).toMatch(/role="radio" aria-checked="false" class="setw-rowstyle">.*?Detailed<\/span><\/button>/);
  });
});
