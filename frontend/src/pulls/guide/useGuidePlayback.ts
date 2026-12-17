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
import { useLayoutEffect, useRef, useState, type Dispatch } from 'react';
import type { GuideCue } from './contracts';
import type { GuideEvent, GuidePlayer } from './player';
import { useGuideNarration } from './useGuideNarration';

type Speed = Extract<GuideEvent, { type: 'tick' }>['speed'];

type Bookmark = { text: string; offset: number };

type SpeechProgress = {
  start: number;
  boundary?: (offset: number) => void;
  end: () => void;
  failed: () => void;
};

function narrate(text: string, voice: SpeechSynthesisVoice, speed: Speed, { start, boundary, end, failed }: SpeechProgress) {
  const utterance = new SpeechSynthesisUtterance(text.slice(start));
  utterance.voice = voice;
  utterance.lang = voice.lang;
  utterance.rate = speed * 0.94;
  const engine = window.speechSynthesis;
  let pending = start < text.length;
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
      if (pending) boundary?.(start + event.charIndex);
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
      end();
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
  const narration = useGuideNarration(player.scene, player.index);
  const { text, waiting, onFailure, language } = narration;
  const [previewing, setPreviewing] = useState(false);
  // Each detour has its own position. A preview must never update it.
  const offsets = useRef(new WeakMap<GuideCue, Bookmark>());
  const latest = useRef({ player, dispatch });
  useLayoutEffect(() => { latest.current = { player, dispatch }; });

  const cue = player.scene.cues[player.index];
  const playing = player.paused === null;
  const replay = player.replay !== undefined;
  const moving = !player.reducedMotion && ((playing && !waiting) || replay);
  const speaker = muted || player.reducedMotion ? undefined : narration.speaker;
  const voice = speaker !== undefined;
  const preview = () => {
    if (playing || replay) dispatch({ type: 'pause', reason: 'user' });
    setPreviewing(!previewing);
  };

  useLayoutEffect(() => {
    let animation: number;
    let speech: ReturnType<typeof narrate> | undefined;
    let stopped = false;
    const stop = () => {
      stopped = true;
      cancelAnimationFrame(animation);
      speech?.stop();
    };
    const pause = () => {
      const { player, dispatch } = latest.current;
      stop();
      setPreviewing(false);
      if (player.paused === null || player.replay || player.waitingFor) dispatch({ type: 'pause', reason: 'hidden' });
    };
    if (!active || document.hidden) {
      pause();
      return;
    }
    const changed = () => { if (document.hidden) pause(); };
    document.addEventListener('visibilitychange', changed);
    window.addEventListener('blur', pause);
    if (previewing && speaker && !moving) {
      const sample = new Intl.Segmenter(language, { granularity: 'sentence' }).segment(text).containing(0)?.segment ?? text;
      speech = narrate(sample, speaker, speed, {
        start: 0, end: () => setPreviewing(false), failed: () => { setPreviewing(false); onFailure(speaker); },
      });
    }
    else if (moving) {
      let previous = performance.now();
      let progress = latest.current.player.progress;
      const speak = () => {
        if (progress === 0) offsets.current.delete(cue);
        if (!speaker || replay) return;
        const bookmark = offsets.current.get(cue);
        speech = narrate(text, speaker, speed, {
          start: bookmark?.text === text ? bookmark.offset : 0,
          boundary: offset => offsets.current.set(cue, { text, offset }),
          end: () => offsets.current.set(cue, { text, offset: text.length }),
          failed: () => onFailure(speaker),
        });
      };
      const tick = (now: number) => {
        if (stopped) return;
        const { player, dispatch } = latest.current;
        // Replay can reset this same cue while it is still playing.
        if (player.progress < progress) {
          speech?.stop();
          progress = player.progress;
          speak();
        }
        progress = player.progress;
        dispatch({ type: 'tick', elapsedMs: now - previous, speed, voice, waitingOnVoice: speech?.waiting() });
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
  }, [active, cue, moving, replay, speaker, speed, voice, text, onFailure, language, previewing]);

  return { voice, unavailable: !narration.speaker, narration: { ...narration, previewing, preview, stopPreview: () => setPreviewing(false) } };
}

export type GuideNarration = ReturnType<typeof useGuidePlayback>['narration'];
