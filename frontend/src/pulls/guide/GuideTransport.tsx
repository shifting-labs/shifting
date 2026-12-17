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
import { ArrowRight, Captions, ChevronLeft, ChevronRight, CirclePause, Languages, MessageCircleQuestion, Pause, Play, Rabbit, RotateCcw, Volume2, VolumeX } from 'lucide-react';
import { useId, useState } from 'react';
import { guideLanguages, voiceId } from './narration';
import type { GuidePlayer } from './player';
import { isGuideLanguage } from './useGuideNarration';
import type { GuideNarration } from './useGuidePlayback';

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
  narration: GuideNarration;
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

function NarrationStatus({ narration }: { narration: GuideNarration }) {
  const { waiting, state, downloading, download, retry, failed } = narration;
  if (waiting) return <div className="pg-small" role="status">Translating on this Mac…</div>;
  if (state === 'missing') return <div className="pg-small" role="status">Download the languages to translate on this Mac.
    <button type="button" className="pg-link" disabled={downloading} onClick={download}>{downloading ? 'Downloading…' : 'Download'}</button>
  </div>;
  if (state === 'failed') return <div className="pg-small" role="status">Couldn’t translate this chapter.
    <button type="button" className="pg-link" onClick={retry}>Try again</button>
  </div>;
  if (state === 'unavailable') return <div className="pg-small" role="status">Translation is unavailable on this Mac. Choose Original language for narration.</div>;
  if (failed) return <div className="pg-small" role="status">This voice couldn’t play. Choose another voice in Narration.</div>;
  return null;
}

function NarrationMenu({ narration, voice, open, onOpen }: { narration: GuideNarration; voice: boolean; open: boolean; onOpen: (open: boolean) => void }) {
  const id = useId();
  const { choice, choose, language, selected, options } = narration;
  const title = guideLanguages[language] + (selected ? ' · ' + selected.name : ' · No local voice');
  return <>
    <button type="button" className="pg-icon pg-language" aria-label="Narration language and voice" title={'Narration · ' + title}
      aria-haspopup="dialog" popoverTarget={id}><Languages />{choice.language !== 'auto' && <span>{language.toUpperCase()}</span>}</button>
    <div id={id} className="pg-narration" popover="auto" role="dialog" aria-label="Narration"
      onBeforeToggle={event => {
        const open = event.newState === 'open';
        onOpen(open);
        if (!open) narration.stopPreview();
      }}>
      <div className="pg-inline">
        <strong>Narration</strong>
        <button type="button" className="pg-link" disabled={!voice} onClick={narration.preview}>
          {narration.previewing ? <><Pause />Stop preview</> : <><Play />Preview voice</>}
        </button>
      </div>
      <label>Language
        <select value={choice.language} onChange={event => {
          const value = event.target.value;
          narration.stopPreview();
          if (value === 'auto' || isGuideLanguage(value)) choose({ language: value, voice: '' });
        }}>
          <option value="auto">Original language</option>
          {Object.entries(guideLanguages).map(([code, name]) => <option key={code} value={code}>{name}</option>)}
        </select>
      </label>
      <label>Voice
        <select disabled={!selected} value={selected && voiceId(selected) === choice.voice ? choice.voice : ''}
          onChange={event => choose({ ...choice, voice: event.target.value })}>
          <option value="">{selected ? 'Automatic · ' + options[0].name : 'No local voice'}</option>
          {options.map(option => <option key={voiceId(option)} value={voiceId(option)}>{option.name} · {option.lang}</option>)}
        </select>
      </label>
      {open && <NarrationStatus narration={narration} />}
      <p>Add Enhanced or Premium voices in System Settings → Accessibility → Read &amp; Speak.</p>
    </div>
  </>;
}

export default function GuideTransport({ player, speed, voice, narration, captions, next, gate, togglePlay, step, replay,
  ask, toggleVoice, toggleCaptions, toggleMotion, setSpeed }: Props) {
  const [menuOpen, setMenuOpen] = useState(false);
  const { scene, index, progress, paused, reducedMotion } = player;
  const playing = paused === null || !!player.replay;
  const playLabel = playing ? 'Pause' : next ?? (reducedMotion ? 'Next idea' : paused === 'ready' ? 'Play' : 'Resume');
  const unavailable = !narration.speaker;
  const muteLabel = unavailable ? 'Voice unavailable · captions on' : voice ? 'Mute narration' : 'Enable narration';
  const Icon = playing ? Pause : next || reducedMotion ? ArrowRight : Play;
  const reason = gate ? reasons.prediction : reducedMotion ? 'Reduced motion' : paused && !player.replay ? reasons[paused] : null;
  return <footer className="pg-transport">
    {!menuOpen && <NarrationStatus narration={narration} />}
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
        <NarrationMenu narration={narration} voice={voice} open={menuOpen} onOpen={setMenuOpen} />
        <button type="button" className="pg-icon" aria-label={muteLabel} title={muteLabel} disabled={unavailable || reducedMotion} onClick={toggleVoice}>
          {voice ? <Volume2 /> : <VolumeX />}</button>
      </div>
      <Button className="pg-ask" type="button" variant="outline" size="sm" title="Ask a question (?)" onClick={ask}><MessageCircleQuestion size={15} />Ask</Button>
    </div>
  </footer>;
}
