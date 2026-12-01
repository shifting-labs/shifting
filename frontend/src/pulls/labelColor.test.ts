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
import { nearestLabelColor } from '@shifting/ui/slate';
import { expect, it } from 'vitest';

it.each([
  ['d73a4a', 'red'], ['e99695', 'red'], ['fbca04', 'amber'], ['fef2c0', 'amber'], ['0e8a16', 'green'], ['c2e0c6', 'green'],
  ['008672', 'teal'], ['bfdadc', 'teal'], ['0075ca', 'blue'], ['#1D76DB', 'blue'], ['5319e7', 'purple'], ['d4c5f9', 'purple'],
  ['d876e3', 'purple'], ['ff69b4', 'pink'], ['ededed', 'gray'], ['cfd3d7', 'gray'], ['000000', 'gray'], ['not-a-color', 'gray'], [null, 'gray'],
])('draws the label color %s as %s', (hex, expected) => {
  expect(nearestLabelColor(hex)).toBe(expected);
});
