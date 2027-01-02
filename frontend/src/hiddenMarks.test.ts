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
  expect(withHiddenMarks('cu\u00adrl a\u2061b\u2028c\u{e0041}')).toBe('cu⟨U+00AD⟩rl a⟨U+2061⟩b⟨U+2028⟩c⟨U+E0041⟩');
  // A joiner between Latin letters, and bytes carried in selectors after the one an emoji may have.
  expect(withHiddenMarks('ad\u200cmin \u2764\ufe0f\ufe01\u{e0101}')).toBe('ad⟨U+200C⟩min \u2764\ufe0f⟨U+FE01⟩⟨U+E0101⟩');
  // What an emoji, Persian, Hindi and a Japanese name need stays.
  for (const plain of ['const naïve = "日本語 ✅ 👩‍💻 שלום";\n\tx', '', '\u2764\ufe0f\u200d\u{1f525} 1\ufe0f\u20e3 \u{1f44d}\u{1f3fd} \u{1f9d1}\u{1f3fd}\u200d\u{1f9b0}',
    '\u{1f3f4}\u{e0067}\u{e0062}\u{e0073}\u{e0063}\u{e0074}\u{e007f}', 'می\u200cرود क्\u200dष 葛\u{e0100}']) expect(withHiddenMarks(plain)).toBe(plain);
});
