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
import { besideFits, besideWidth } from './PageBeside';

it('fits a page beside the app only with room for both, and keeps each side above its minimum', () => {
  expect([besideFits(1039), besideFits(1040)]).toEqual([false, true]);
  expect(besideWidth(null, 1240)).toBe(620);
  expect(besideWidth(300, 1240)).toBe(480);
  expect(besideWidth(900, 1240)).toBe(680);
  expect(besideWidth(700, 1240)).toBe(680);
  expect(besideWidth(600, 1240)).toBe(600);
});
