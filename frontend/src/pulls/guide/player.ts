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
import type { GuideExchange, GuideLesson, GuideMoment, GuideScene } from './contracts';

type Pause = 'user' | 'hidden' | 'drawer' | 'evidence';
type Anchor = Pick<GuideMoment, 'selected' | 'source' | 'line'>;

export type GuidePlayer = {
  scene: GuideScene;
  index: number;
  progress: number;
  anchor: Anchor;
  choices: ReadonlyMap<string, string>;
  paused: Pause | 'ready' | 'select' | 'ask' | 'answer' | 'step' | 'prediction' | 'feedback' | 'end' | 'restored' | null;
  waitingFor?: string;
  replay?: { focus: string[]; progress: number };
  reducedMotion: boolean;
  parent?: GuidePlayer;
};

export type GuideEvent =
  | { type: 'play' | 'replay' | 'back' }
  | { type: 'pause'; reason: Pause }
  | { type: 'motion'; reduced: boolean }
  | { type: 'tick'; elapsedMs: number; speed: 0.75 | 1 | 1.25 | 1.5; voice: boolean; waitingOnVoice?: boolean }
  | { type: 'step'; direction: -1 | 1 }
  | { type: 'idea'; index: number }
  | { type: 'predict'; choice: string }
  | { type: 'select'; anchor: Anchor }
  | { type: 'ask'; requestId: string }
  | { type: 'reply'; exchange: GuideExchange };

const REPLAY_MS = 2600;
const TRAVEL_MS = 1000;

function duration(voice: boolean): number {
  return voice ? 5200 : 6500;
}

export function startScene(scene: GuideScene, reducedMotion = false): GuidePlayer {
  return { scene, index: 0, progress: 0, anchor: {}, choices: new Map(), paused: 'ready', reducedMotion };
}

/** Detours carry their own source moment, so a saved detour can find the way back even after a restart. */
export function resumeGuide(lesson: GuideLesson, reducedMotion = false): GuidePlayer {
  const { scenes, exchanges } = lesson;
  const moments: { scene: GuideScene; moment: GuideMoment }[] = [];
  let moment = lesson.moment;
  for (let index = exchanges.length - 1; moment && index >= 0; index--) {
    const exchange = exchanges[index];
    if (exchange.scene?.key === moment.scene) {
      moments.push({ scene: exchange.scene, moment });
      moment = exchange.moment;
    }
  }
  const root = scenes.find(scene => scene.key === moment?.scene);
  if (!root || !moment) return startScene(scenes[0], reducedMotion);
  moments.push({ scene: root, moment });
  let player = startScene(root, reducedMotion);
  for (const saved of moments.reverse()) {
    const index = saved.scene.cues.findIndex(cue => cue.id === saved.moment.cue);
    if (index < 0) break;
    const { selected, source, line, choice, progress, cue } = saved.moment;
    player = {
      ...startScene(saved.scene, reducedMotion), index, progress, anchor: { selected, source, line }, paused: 'restored',
      parent: saved.scene === root ? undefined : player, choices: new Map(choice ? [[cue, choice]] : []),
    };
  }
  return player;
}

export function guideMoment({ scene, index, progress, anchor, choices }: GuidePlayer): GuideMoment {
  const cue = scene.cues[index].id;
  return { scene: scene.key, cue, progress, ...anchor, choice: choices.get(cue) };
}

/** How far a chapter can be read: up to its first unanswered prediction, or to the idea already reached if that is further. */
export function lastOpenIdea({ scene, index, choices }: GuidePlayer): number {
  const question = scene.cues.findIndex(cue => cue.predict && !choices.has(cue.id));
  return Math.max(index, question < 0 ? scene.cues.length - 1 : question);
}

/** The renderer can interpolate paths and values directly, including after a seek. The replay never advances the lesson clock. */
export function guideFrame(player: GuidePlayer, voice: boolean) {
  const { scene, index, progress, replay, reducedMotion, choices } = player;
  const cue = scene.cues[index];
  const choice = choices.get(cue.id);
  const elapsed = replay ? replay.progress * REPLAY_MS : progress * duration(voice);
  return {
    cue, previous: index > 0 ? scene.cues[index - 1] : undefined,
    motion: reducedMotion ? 1 : Math.min(1, elapsed / TRAVEL_MS),
    focus: replay?.focus ?? cue.focus,
    travel: replay ? cue.edges.filter(edge => replay.focus.includes(edge.id)).map(edge => edge.id) : cue.travel,
    prediction: choice === undefined && (progress === 1 || reducedMotion) ? cue.predict : undefined,
    feedback: cue.predict?.choices.find(option => option.id === choice)?.feedback,
    end: index === scene.cues.length - 1 && (progress === 1 || reducedMotion) && (!cue.predict || choice !== undefined),
  };
}

function paused(player: GuidePlayer, reason: GuidePlayer['paused']): GuidePlayer {
  return { ...player, paused: reason, replay: undefined, waitingFor: undefined };
}

function advance(player: GuidePlayer, direction: -1 | 1, automatic: boolean): GuidePlayer {
  const { scene, index, choices } = player;
  const cue = scene.cues[index];
  if (direction === 1 && cue.predict && !choices.has(cue.id)) return { ...paused(player, 'prediction'), progress: 1 };
  const next = index + direction;
  if (next < 0) return player;
  if (next === scene.cues.length) return { ...paused(player, 'end'), progress: 1 };
  return { ...paused(player, automatic ? null : 'step'), index: next, progress: automatic ? 0 : 1, anchor: {} };
}

/**
 * Feed elapsed time only while playing or replaying. Dispatch pause(hidden) when the host hides the mounted
 * Summary or loses focus. A response arriving after the user moved away stays in the lesson's question history.
 */
export function guidePlayer(player: GuidePlayer, event: GuideEvent): GuidePlayer {
  const { scene, index, replay, choices, reducedMotion } = player;
  const cue = scene.cues[index];
  switch (event.type) {
    case 'play':
      if (reducedMotion) return player;
      if (player.progress === 1) return advance(player, 1, true);
      return paused(player, null);
    case 'pause':
      return paused(player, event.reason);
    case 'motion':
      return { ...paused(player, 'user'), reducedMotion: event.reduced };
    case 'tick': {
      if (reducedMotion || !Number.isFinite(event.elapsedMs) || event.elapsedMs <= 0) return player;
      const elapsed = event.elapsedMs * event.speed;
      if (replay) {
        const progress = replay.progress + elapsed / REPLAY_MS;
        return { ...player, replay: progress >= 1 ? undefined : { ...replay, progress } };
      }
      if (player.paused !== null) return player;
      const progress = player.progress + elapsed / duration(event.voice);
      // A long caption can outlast the nominal cue. Keep the picture in place until its last word.
      if (event.waitingOnVoice && progress >= 1) return player;
      return progress >= 1 ? advance(player, 1, true) : { ...player, progress };
    }
    case 'step':
      return advance(player, event.direction, false);
    case 'idea':
      return { ...paused(player, 'step'), index: Math.max(0, Math.min(event.index, lastOpenIdea(player))), progress: 1, anchor: {} };
    case 'predict':
      if ((!reducedMotion && player.progress !== 1) || !cue.predict?.choices.some(option => option.id === event.choice) || choices.has(cue.id)) return player;
      return { ...paused(player, 'feedback'), choices: new Map(choices).set(cue.id, event.choice) };
    case 'replay':
      return { ...paused(player, reducedMotion ? 'step' : null), progress: 0 };
    case 'select':
      return { ...paused(player, 'select'), anchor: event.anchor };
    case 'ask':
      return { ...paused(player, 'ask'), waitingFor: event.requestId };
    case 'reply': {
      const { id, moment, action, scene: detour, focus } = event.exchange;
      if (player.waitingFor !== id || moment.scene !== scene.key || moment.cue !== cue.id) return player;
      const held = paused(player, 'answer');
      if (action === 'detour' && detour) return { ...startScene(detour, reducedMotion), parent: held };
      if (action === 'replay') return { ...held, replay: { focus, progress: 0 } };
      return held;
    }
    case 'back': {
      // A question within a detour first closes its own answer, leaving that detour on screen.
      const closeQuestion = player.paused === 'ask' || player.paused === 'answer';
      return { ...paused(closeQuestion ? player : player.parent ?? player, 'restored'), reducedMotion };
    }
  }
}
