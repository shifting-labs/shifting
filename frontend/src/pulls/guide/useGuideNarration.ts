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
import { useEffect, useMemo, useState } from 'react';
import type { CaptionTranslation } from '../../dictation/contracts';
import type { GuideCue, GuideScene } from './contracts';
import { captionLanguage, guideLanguages, matchingVoices, spokenText, voiceId, type GuideLanguage } from './narration';

type Preference = { language: GuideLanguage | 'auto'; voice: string };
const preferenceKey = 'shifting.guide.narration';

export function isGuideLanguage(value: unknown): value is GuideLanguage {
  return typeof value === 'string' && Object.hasOwn(guideLanguages, value);
}

function preference(): Preference {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(preferenceKey) ?? 'null');
    if (typeof value === 'object' && value && 'language' in value && 'voice' in value && typeof value.voice === 'string') {
      const { language, voice } = value;
      if (language === 'auto' || isGuideLanguage(language)) return { language, voice };
    }
  }
  catch { /* Storage is optional. */ }
  return { language: 'auto', voice: '' };
}

function installedVoices() {
  return typeof SpeechSynthesisUtterance === 'function' ? window.speechSynthesis?.getVoices() ?? [] : [];
}

function useTranslation(scene: GuideScene, from: GuideLanguage, to: GuideLanguage) {
  const [attempt, setAttempt] = useState(0);
  const [downloading, setDownloading] = useState(false);
  // Translate the chapter once, omitting any cues already in the chosen language.
  const request = useMemo(() => from === to ? null : {
    from, to, cues: scene.cues.filter(cue => captionLanguage(cue.caption) === from), attempt,
  }, [scene, from, to, attempt]);
  const [result, setResult] = useState<{ request: typeof request; translation: CaptionTranslation }>();
  useEffect(() => {
    if (!request) return;
    let current = true;
    const finish = (translation: CaptionTranslation) => { if (current) setResult({ request, translation }); };
    void window.bridge.translateGuideCaptions(request.from, request.to, request.cues.map(cue => cue.caption))
      .then(finish, () => finish({ state: 'failed' }));
    return () => { current = false; };
  }, [request]);

  const retry = () => setAttempt(value => value + 1);
  const download = async () => {
    setDownloading(true);
    try {
      await window.bridge.downloadGuideTranslation(from, to);
      retry();
    }
    catch { /* Closing Apple's sheet leaves the download available. */ }
    finally { setDownloading(false); }
  };
  const translation = result?.request === request ? result.translation : undefined;
  return { request, translation, retry, download, downloading };
}

export function useGuideNarration(scene: GuideScene, index: number) {
  const [choice, setChoice] = useState(preference);
  const [voices, setVoices] = useState(installedVoices);
  const [failed, setFailed] = useState<SpeechSynthesisVoice>();
  useEffect(() => {
    const engine = window.speechSynthesis;
    if (!engine) return;
    const update = () => setVoices(installedVoices());
    engine.addEventListener('voiceschanged', update);
    update();
    return () => engine.removeEventListener('voiceschanged', update);
  }, []);

  const cue = scene.cues[index];
  const original = useMemo(() => captionLanguage(cue.caption), [cue]);
  const language = choice.language === 'auto' ? original : choice.language;
  const options = useMemo(() => matchingVoices(voices, language), [voices, language]);
  const selected = options.find(voice => voiceId(voice) === choice.voice) ?? options[0];
  const choose = (next: Preference) => {
    setFailed(undefined);
    setChoice(next);
    try { localStorage.setItem(preferenceKey, JSON.stringify(next)); }
    catch { /* The choice still applies to this reader. */ }
  };
  const { request, translation, ...actions } = useTranslation(scene, original, language);
  const translate = (each: GuideCue) => request && translation?.state === 'ready' ? translation.captions[request.cues.indexOf(each)] : undefined;
  const translated = translate(cue);
  const waiting = !!request && !translation;
  const speaker = selected !== failed && (!request || translated) ? selected : undefined;
  return {
    choice, choose, language, options, selected, speaker, waiting, translated, translate, ...actions,
    state: translation?.state, failed: !!selected && selected === failed, onFailure: setFailed,
    text: useMemo(() => spokenText(translated ?? cue.caption), [translated, cue]),
  };
}
