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
import { DailyLearningCard } from './DailyLearning';

const render = (cap: number, usedToday: number) => renderToStaticMarkup(<DailyLearningCard daily={{ cap, usedToday }} error={null} busy={false}
  onSave={() => {}} />);

describe('DailyLearningCard', () => {
  it('shows the daily cap and what today used', () => {
    const markup = render(1_000_000, 420_000);
    expect(markup).toContain('Daily learning');
    expect(markup).toContain('value="1000000"');
    expect(markup).toContain('Used today: 420K of 1M');
    expect(markup).toContain('0 turns them off');
  });

  it('says Off at 0', () => {
    expect(render(0, 0)).toContain('>Off<');
  });
});
