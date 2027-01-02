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
import { withHiddenMarks } from './hiddenMarks';

it('draws what turns text around or hides in it, and leaves the rest as it is', () => {
  expect(withHiddenMarks('if (admin\u202e \u2066) return;')).toBe('if (admin⟨U+202E⟩ ⟨U+2066⟩) return;');
  expect(withHiddenMarks('rm -rf build\u200b /\ufeff')).toBe('rm -rf build⟨U+200B⟩ /⟨U+FEFF⟩');
  for (const plain of ['const naïve = "日本語 ✅ 👩‍💻 שלום";\n\tx', '']) expect(withHiddenMarks(plain)).toBe(plain);
});
