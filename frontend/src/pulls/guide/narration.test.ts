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
import { describe, expect, it } from 'vitest';
import { captionLanguage, matchingVoices, spokenText } from './narration';

function voice(name: string, lang: string, localService = true): SpeechSynthesisVoice {
  return { name, lang, localService, voiceURI: name, default: name === 'Albert' };
}

describe('guide narration', () => {
  it('chooses a voice for the caption independently of the app language', () => {
    expect(captionLanguage('Use the SQL type.')).toBe('en');
    expect(captionLanguage('这段 SQL 会调用 validateInput 来检查输入。')).toBe('zh');
    expect(captionLanguage('結果を確認します。')).toBe('ja');
    expect(captionLanguage('결과를 확인합니다.')).toBe('ko');
  });

  it('prefers higher-quality installed voices over the novelty default and never sends text to a remote voice', () => {
    const voices = [voice('Albert', 'en-US'), voice('Samantha', 'en-US'), voice('Remote (Premium)', 'en', false),
      voice('Ava (Enhanced)', 'en-US'), voice('Zoe (Premium)', 'en_US'), voice('Eddy (Chinese)', 'zh-CN'), voice('Tingting', 'zh_CN')];
    expect(matchingVoices(voices, 'en').map(item => item.name)).toEqual(['Zoe (Premium)', 'Ava (Enhanced)', 'Samantha', 'Albert']);
    expect(matchingVoices(voices, 'zh')[0].name).toBe('Tingting');
    expect(matchingVoices(voices, 'ko')).toEqual([]);
  });

  it('speaks identifiers in words while preserving punctuation, values and non-English prose', () => {
    expect(spokenText('Check `user_name` in TypeOperators — then try the SQLParser.')).toBe('Check user name in Type Operators, then try the S Q L Parser.');
    expect(spokenText('用 HTTPClient 检查 3.14。')).toBe('用 H T T P Client 检查 3.14。');
    expect(spokenText("It's 'Alice' versus 'ALICE'.")).toBe("It's 'Alice' versus 'ALICE'.");
  });
});
