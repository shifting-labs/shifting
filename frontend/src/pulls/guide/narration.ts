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
export const guideLanguages = {
  en: 'English',
  zh: '中文 · Chinese',
  ja: '日本語 · Japanese',
  ko: '한국어 · Korean',
};

export type GuideLanguage = keyof typeof guideLanguages;

// Generated captions default to English. Check kana before Han, since Japanese uses both.
export function captionLanguage(text: string): GuideLanguage {
  if (/[\p{Script=Hiragana}\p{Script=Katakana}]/u.test(text)) return 'ja';
  if (/\p{Script=Hangul}/u.test(text)) return 'ko';
  if (/\p{Script=Han}/u.test(text)) return 'zh';
  return 'en';
}

export function spokenText(text: string): string {
  // Keep the visible caption verbatim. Word boundaries and resume offsets refer to this spoken copy.
  return text.replaceAll('`', '')
    .replace(/(?<=[a-zA-Z0-9])_+(?=[a-zA-Z0-9])/g, ' ')
    .replace(/([a-z])([A-Z])/g, '$1 $2')
    .replace(/([A-Z])([A-Z][a-z])/g, '$1 $2')
    .replace(/\b(API|CI|CLI|CPU|HTTP|ID|PR|SQL|UI|URL)\b/g, word => [...word].join(' '))
    .replace(/\s+—\s+/g, ', ');
}

export function voiceId(voice: SpeechSynthesisVoice) {
  return voice.lang + ':' + (voice.voiceURI || voice.name);
}

// macOS can mark Albert as the default and place character voices first in several languages.
function voiceRank(voice: SpeechSynthesisVoice) {
  const label = voice.name + ' ' + voice.voiceURI;
  if (/\bpremium\b/i.test(label)) return 5;
  if (/\b(enhanced|natural|siri)\b/i.test(label)) return 4;
  if (/^(Albert|Bad News|Bahh|Bells|Boing|Bubbles|Cellos|Eddy|Flo|Fred|Good News|Grandma|Grandpa|Jester|Junior|Kathy|Organ|Ralph|Reed|Rocko|Sandy|Shelley|Superstar|Trinoids|Whisper|Wobble|Zarvox)\b/.test(voice.name)) return 0;
  if (voice.default) return 3;
  if (/^(Samantha|Tingting|Kyoko|Yuna)$/.test(voice.name)) return 2;
  return 1;
}

export function matchingVoices(voices: SpeechSynthesisVoice[], language: GuideLanguage) {
  return voices.filter(voice => voice.localService && voice.lang.split(/[-_]/)[0].toLowerCase() === language)
    .sort((a, b) => voiceRank(b) - voiceRank(a));
}
