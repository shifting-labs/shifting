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
import { ArrowRight, ChevronLeft, ChevronRight, Languages, List, MessageCircleQuestion, Pause, Play } from 'lucide-react';
import { useId, useState } from 'react';
import { guideLanguages, voiceId } from './narration';
import { isGuideLanguage } from './useGuideNarration';
import type { GuideNarration } from './useGuidePlayback';

export type GuideSpeed = 0.75 | 1 | 1.25 | 1.5;
const speeds: GuideSpeed[] = [0.75, 1, 1.25, 1.5];

function NarrationStatus({ narration }: { narration: GuideNarration }) {
  const { waiting, state, downloading, download, retry, failed } = narration;
  if (waiting) return <div className="pg-status" role="status">Translating on this Mac…</div>;
  if (state === 'missing') return <div className="pg-status" role="status">Download the languages to translate on this Mac.
    <button type="button" className="pg-link" disabled={downloading} onClick={download}>{downloading ? 'Downloading…' : 'Download'}</button>
  </div>;
  if (state === 'failed') return <div className="pg-status" role="status">Couldn’t translate this chapter.
    <button type="button" className="pg-link" onClick={retry}>Try again</button>
  </div>;
  if (state === 'unavailable') return <div className="pg-status" role="status">Translation is unavailable on this Mac. Choose Original language for narration.</div>;
  if (failed) return <div className="pg-status" role="status">This voice couldn’t play. Choose another voice in Narration.</div>;
  return null;
}

type Playback = { narration: GuideNarration; speed: GuideSpeed; setSpeed: (value: GuideSpeed) => void; still: boolean; toggleStill: () => void };

function NarrationMenu({ narration, speed, setSpeed, still, toggleStill, open, onOpen }: Playback & { open: boolean; onOpen: (open: boolean) => void }) {
  const id = useId();
  const { choice, choose, language, selected, options, speaker } = narration;
  const title = guideLanguages[language] + (selected ? ' · ' + selected.name : ' · No local voice');
  return <>
    <button type="button" className="pg-icon pg-language" aria-label="Narration settings" title={'Narration · ' + title}
      aria-haspopup="dialog" popoverTarget={id}><Languages />{choice.language !== 'auto' && <span>{language.toUpperCase()}</span>}</button>
    <div id={id} className="pg-narration" popover="auto" role="dialog" aria-label="Narration"
      onBeforeToggle={event => {
        const open = event.newState === 'open';
        onOpen(open);
        if (!open) narration.stopPreview();
      }}>
      <div className="pg-between"><strong>Narration</strong>
        <button type="button" className="pg-link" disabled={!speaker || still} onClick={narration.preview}>
          {narration.previewing ? <><Pause />Stop preview</> : <><Play />Preview voice</>}
        </button>
      </div>
      <div className="pg-between" role="group" aria-label="Speed"><span>Speed</span><span className="pg-chips">{speeds.map(value =>
        <button type="button" key={value} aria-pressed={value === speed} onClick={() => setSpeed(value)}>{value}×</button>)}</span></div>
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
      <label className="pg-still"><input type="checkbox" checked={still} onChange={toggleStill} />Change pages without turning them</label>
    </div>
  </>;
}

export type PageMark = { page: number; label: string; current: boolean; seen: boolean };

/** Under the book: reading aloud, the pages, and the way to the contents and to a question. Shut, it only holds its place. */
export default function GuideFooter({ reading, marks, page, single, onPage, onTurn, onContents, onAsk }: {
  reading: (Playback & { playing: boolean; canListen: boolean; status: string | null; news: string | null; onNews: () => void; onListen: () => void }) | null;
  marks: PageMark[];
  page: string;
  single: boolean;
  onPage?: (page: number) => void;
  onTurn?: (direction: -1 | 1) => void;
  onContents?: () => void;
  onAsk?: () => void;
}) {
  const [menuOpen, setMenuOpen] = useState(false);
  const first = marks[0]?.current ?? true;
  const last = marks.at(-1)?.current ?? true;
  const still = reading?.still && !reading.playing;
  return <footer className="pg-foot">
    {reading && !menuOpen && <NarrationStatus narration={reading.narration} />}
    <div className="pg-foot__row">
      <div className="pg-foot__listen">
        <Button type="button" size="sm" variant="outline" disabled={!reading?.canListen} title={still ? 'Next idea (Space)' : 'Listen (Space)'} onClick={reading?.onListen}>
          {reading?.playing ? <><Pause />Pause</> : still ? <><ArrowRight />Next idea</> : <><Play />Listen</>}</Button>
        {reading && <NarrationMenu {...reading} open={menuOpen} onOpen={setMenuOpen} />}
        {reading?.status && !single && <span className="pg-quiet pg-clip" role="status">{reading.status}</span>}
        {reading?.news && <button type="button" className="pg-link pg-clip" onClick={reading.onNews}>{reading.news}</button>}
      </div>
      <nav className="pg-marks" aria-label="Pages">
        <button type="button" className="pg-icon" aria-label="Turn back" title="Previous page (←)" disabled={!onTurn || first} onClick={() => onTurn?.(-1)}><ChevronLeft /></button>
        {single ? <span className="pg-marks__page">{page}</span> : marks.map(mark => <button type="button" key={mark.page} className="pg-mark" aria-label={`Page ${mark.page}, ${mark.label}`}
          title={`Page ${mark.page}, ${mark.label}`} aria-current={mark.current ? 'page' : undefined} data-seen={mark.seen || undefined} onClick={() => onPage?.(mark.page)}><i /></button>)}
        <button type="button" className="pg-icon" aria-label="Turn on" title="Next page (→)" disabled={!onTurn || last} onClick={() => onTurn?.(1)}><ChevronRight /></button>
      </nav>
      <div className="pg-foot__go">
        <Button type="button" size="sm" variant="ghost" disabled={!onContents} onClick={onContents}><List />Contents</Button>
        <Button type="button" size="sm" variant="outline" disabled={!onAsk} title={onAsk ? 'Ask a question (?)' : undefined} onClick={onAsk}><MessageCircleQuestion />Ask</Button>
      </div>
    </div>
  </footer>;
}
