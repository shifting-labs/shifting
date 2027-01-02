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
/** Characters that show nothing and turn around the text beside them, or hide in it: code that has them reads as something else than it does. */
const HIDDEN = /[\p{Default_Ignorable_Code_Point}\u2028\u2029]/v;
/**
 * The same characters where honest text needs them: inside an emoji, once after a Chinese character to choose its form, and after a letter of a script
 * that joins its letters, as Persian and Hindi do. Anywhere else, as between two Latin letters, they only hide.
 */
const HONEST = new RegExp([
  /\p{RGI_Emoji_Tag_Sequence}/v,
  /(?<=[\p{Extended_Pictographic}\p{Emoji_Modifier}\ufe0f])\u200d(?=\p{Extended_Pictographic})/v,
  /(?<=\p{Extended_Pictographic})[\ufe0e\ufe0f]|(?<=[0-9#*])\ufe0f(?=\u20e3)/v,
  /(?<=\p{sc=Han})[\ufe00-\ufe0f\u{e0100}-\u{e01ef}]/v,
  // eslint-disable-next-line no-misleading-character-class -- each stands for itself
  /(?<=[\p{scx=Arab}\p{scx=Syrc}\p{scx=Mong}\p{scx=Deva}\p{scx=Beng}\p{scx=Guru}\p{scx=Gujr}\p{scx=Orya}\p{scx=Taml}\p{scx=Telu}\p{scx=Knda}\p{scx=Mlym}\p{scx=Sinh}\p{scx=Khmr}\p{scx=Mymr}])[\u200c\u200d\u180b-\u180f]/v,
].map(part => part.source).join('|'), 'v');
const MARKS = new RegExp(`${HONEST.source}|(${HIDDEN.source})`, 'gv');

/** Code or a command with each such character drawn as its number, as in ⟨U+202E⟩, so nobody approves what they can't see. */
export const withHiddenMarks = (text: string): string => !HIDDEN.test(text) ? text
  : text.replace(MARKS, (match: string, hidden?: string) => hidden === undefined ? match : `⟨U+${(hidden.codePointAt(0) ?? 0).toString(16).toUpperCase().padStart(4, '0')}⟩`);
