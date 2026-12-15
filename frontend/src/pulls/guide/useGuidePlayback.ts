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
import { useEffect, useLayoutEffect, useRef, useState, type Dispatch } from 'react';
import type { GuideCue } from './contracts';
import type { GuideEvent, GuidePlayer } from './player';

type Speed = Extract<GuideEvent, { type: 'tick' }>['speed'];

function localVoice(): SpeechSynthesisVoice | undefined {
  if (typeof SpeechSynthesisUtterance !== 'function') return undefined;
  const local = window.speechSynthesis?.getVoices().filter(voice => voice.localService) ?? [];
  const language = (document.documentElement.lang || navigator.language).split('-')[0];
  // On macOS the first/default entry can be a novelty voice.
  const candidates = local.filter(voice => voice.lang.split(/[-_]/)[0] === language);
  return candidates.find(voice => voice.name === 'Samantha') ?? candidates.find(voice => voice.default) ?? candidates[0];
}

/** Keep word offsets on the actual cue so that a detour can speak independently of the paused explanation. */
function narrate(cue: GuideCue, offsets: WeakMap<GuideCue, number>, voice: SpeechSynthesisVoice, speed: Speed, failed: () => void) {
  const start = offsets.get(cue) ?? 0;
  const utterance = new SpeechSynthesisUtterance(cue.caption.slice(start));
  utterance.voice = voice;
  utterance.lang = voice.lang;
  utterance.rate = speed;
  const engine = window.speechSynthesis;
  let pending = start < cue.caption.length;
  let timeout: number;
  function stop() {
    if (!pending) return;
    pending = false;
    window.clearTimeout(timeout);
    engine.cancel();
  }
  function fallback() {
    if (!pending) return;
    stop();
    failed();
  }
  if (pending) {
    utterance.onboundary = event => {
      if (pending) offsets.set(cue, start + event.charIndex);
    };
    utterance.onstart = () => {
      if (!pending) return;
      window.clearTimeout(timeout);
      // A synthesizer that never reports the last word must not strand the player.
      timeout = window.setTimeout(fallback, 60_000);
    };
    utterance.onend = () => {
      if (!pending) return;
      pending = false;
      window.clearTimeout(timeout);
      offsets.set(cue, cue.caption.length);
    };
    utterance.onerror = fallback;
    timeout = window.setTimeout(fallback, 4000);
    try { engine.speak(utterance); }
    catch { fallback(); }
  }
  return { stop, waiting: () => pending };
}

/** Only the mounted, visible player owns the clock. Speech is optional and never uses a remote voice. */
export function useGuidePlayback(player: GuidePlayer, dispatch: Dispatch<GuideEvent>, active: boolean, speed: Speed, muted: boolean) {
  const [selected, setSelected] = useState(localVoice);
  const [failed, setFailed] = useState(false);
  const offsets = useRef(new WeakMap<GuideCue, number>());
  const latest = useRef({ player, dispatch });
  useLayoutEffect(() => { latest.current = { player, dispatch }; });
  useEffect(() => {
    const engine = window.speechSynthesis;
    if (!engine) return;
    const update = () => setSelected(localVoice());
    engine.addEventListener('voiceschanged', update);
    update();
    return () => engine.removeEventListener('voiceschanged', update);
  }, []);

  const cue = player.scene.cues[player.index];
  const playing = player.paused === null;
  const replay = player.replay !== undefined;
  const moving = !player.reducedMotion && (playing || replay);
  const speaker = muted || failed || player.reducedMotion ? undefined : selected;
  const voice = speaker !== undefined;

  useLayoutEffect(() => {
    let animation: number;
    let narration: ReturnType<typeof narrate> | undefined;
    let stopped = false;
    const stop = () => {
      stopped = true;
      cancelAnimationFrame(animation);
      narration?.stop();
    };
    const pause = () => {
      const { player, dispatch } = latest.current;
      stop();
      if (player.paused === null || player.replay || player.waitingFor) dispatch({ type: 'pause', reason: 'hidden' });
    };
    if (!active || document.hidden) {
      pause();
      return;
    }
    const changed = () => { if (document.hidden) pause(); };
    document.addEventListener('visibilitychange', changed);
    window.addEventListener('blur', pause);
    if (moving) {
      let previous = performance.now();
      let progress = latest.current.player.progress;
      const speak = () => {
        if (progress === 0) offsets.current.delete(cue);
        if (speaker && !replay) narration = narrate(cue, offsets.current, speaker, speed, () => setFailed(true));
      };
      const tick = (now: number) => {
        if (stopped) return;
        const { player, dispatch } = latest.current;
        // Replay can reset this same cue while it is still playing.
        if (player.progress < progress) {
          narration?.stop();
          progress = player.progress;
          speak();
        }
        progress = player.progress;
        dispatch({ type: 'tick', elapsedMs: now - previous, speed, voice, waitingOnVoice: narration?.waiting() });
        previous = now;
        animation = requestAnimationFrame(tick);
      };
      speak();
      animation = requestAnimationFrame(tick);
    }
    return () => {
      stop();
      document.removeEventListener('visibilitychange', changed);
      window.removeEventListener('blur', pause);
    };
  }, [active, cue, moving, replay, speaker, speed, voice]);

  return { voice, unavailable: !selected || failed };
}
