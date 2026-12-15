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
import { Button } from '@shifting/ui/slate';
import { ArrowRight, Captions, ChevronLeft, ChevronRight, CirclePause, MessageCircleQuestion, Pause, Play, Rabbit, RotateCcw, Volume2, VolumeX } from 'lucide-react';
import type { GuidePlayer } from './player';

export type GuideSpeed = 0.75 | 1 | 1.25 | 1.5;
const speeds: GuideSpeed[] = [0.75, 1, 1.25, 1.5];

const reasons = {
  user: 'Paused', hidden: 'Paused while away', drawer: 'Paused to explore', evidence: 'Inspecting evidence', ready: 'Ready',
  select: 'Selected', ask: 'Asking', answer: 'Paused for answer', step: 'Stepping', prediction: 'Make a prediction',
  feedback: 'Prediction answered', end: 'Scene complete', restored: 'Back at your frame',
};

type Props = {
  player: GuidePlayer;
  speed: GuideSpeed;
  voice: boolean;
  unavailable: boolean;
  captions: boolean;
  next?: string;
  gate: boolean;
  togglePlay: () => void;
  step: (direction: -1 | 1) => void;
  replay: () => void;
  ask: () => void;
  toggleVoice: () => void;
  toggleCaptions: () => void;
  toggleMotion: () => void;
  setSpeed: (value: GuideSpeed) => void;
};

export default function GuideTransport({ player, speed, voice, unavailable, captions, next, gate, togglePlay, step, replay,
  ask, toggleVoice, toggleCaptions, toggleMotion, setSpeed }: Props) {
  const { scene, index, progress, paused, reducedMotion } = player;
  const playing = paused === null || !!player.replay;
  const playLabel = playing ? 'Pause' : next ?? (reducedMotion ? 'Next idea' : paused === 'ready' ? 'Play' : 'Resume');
  const muteLabel = unavailable ? 'Voice unavailable · captions on' : voice ? 'Mute narration' : 'Enable narration';
  const Icon = playing ? Pause : next || reducedMotion ? ArrowRight : Play;
  const reason = gate ? reasons.prediction : reducedMotion ? 'Reduced motion' : paused && !player.replay ? reasons[paused] : null;
  return <footer className="pg-transport">
    <div className="pg-track" aria-label={`Idea ${index + 1} of ${scene.cues.length}`} role="img">
      {scene.cues.map((cue, i) => <span key={cue.id}><i style={{ transform: `scaleX(${i < index || (i === index && reducedMotion) ? 1 : i === index ? progress : 0})` }} /></span>)}
    </div>
    <div className="pg-controls">
      <div className="pg-control-group">
        <button className="pg-icon" type="button" aria-label="Previous idea" title="Previous idea (←)" disabled={index === 0} onClick={() => step(-1)}><ChevronLeft /></button>
        <Button className="pg-play" size="sm" type="button" title={gate ? 'Answer the prediction to continue' : playLabel + ' (Space)'} onClick={togglePlay}
          disabled={gate} aria-label={playLabel}><Icon size={14} fill={next || reducedMotion ? 'none' : 'currentColor'} />{playLabel}</Button>
        <button className="pg-icon" type="button" aria-label="Next idea" title={gate ? 'Answer the prediction to continue' : 'Next idea (→)'}
          disabled={gate || !!next} onClick={() => step(1)}><ChevronRight /></button>
        <button className="pg-icon" type="button" aria-label="Replay idea" title="Replay idea (R)" onClick={replay}><RotateCcw /></button>
        {reason && <span className="pg-reason"><CirclePause size={13} />{reason}</span>}
      </div>
      <div className="pg-control-group pg-settings">
        <button type="button" className="pg-icon" aria-label="Playback speed" title="Change speed" disabled={reducedMotion}
          onClick={() => setSpeed(speeds[(speeds.indexOf(speed) + 1) % speeds.length])}>{speed}×</button>
        <button type="button" className="pg-icon" aria-label="Reduce motion" title="Reduce motion" aria-pressed={reducedMotion} onClick={toggleMotion}><Rabbit /></button>
        <button type="button" className="pg-icon" aria-label="Captions" title={voice ? 'Captions (C)' : 'Captions stay on without narration'}
          disabled={!voice} aria-pressed={captions || !voice} onClick={toggleCaptions}><Captions /></button>
        <button type="button" className="pg-icon" aria-label={muteLabel} title={muteLabel} disabled={unavailable || reducedMotion} onClick={toggleVoice}>
          {voice ? <Volume2 /> : <VolumeX />}</button>
      </div>
      <Button className="pg-ask" type="button" variant="outline" size="sm" title="Ask a question (?)" onClick={ask}><MessageCircleQuestion size={15} />Ask</Button>
    </div>
  </footer>;
}
