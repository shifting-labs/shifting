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
import { ArrowLeft, ChevronRight, FileCode2, LoaderCircle, Sparkles } from 'lucide-react';
import { useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { forgetCached, getCached } from '../../dataCache';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideExchange, GuideLesson, GuideMoment } from './contracts';
import GuideDiagram from './GuideDiagram';
import GuidePanels, { basis, GuideTabs, sourceLabel, type Panel } from './GuidePanels';
import GuideTransport, { type GuideSpeed } from './GuideTransport';
import { guideFrame, guideMoment, guidePlayer, resumeGuide, startScene, type GuideEvent, type GuidePlayer } from './player';
import { useGuidePlayback } from './useGuidePlayback';
import type { GuideSession } from './useGuideSession';

type Props = {
  session: GuideSession;
  lesson: GuideLesson;
  scope: string;
  header: (actions?: ReactNode) => ReactNode;
  active: boolean;
  onGuideDraft?: PendingReviewCommentChange;
};

function reduce(player: GuidePlayer, event: GuideEvent | { type: 'jump'; player: GuidePlayer }) {
  return event.type === 'jump' ? event.player : guidePlayer(player, event);
}

// Remember only the playhead and the last explicitly saved Recall when leaving the reader.
function useBookmark({ active, session, lesson }: Props, player: GuidePlayer) {
  const latest = useRef<() => void>(() => {});
  const initial = useRef(guideMoment(player));
  useLayoutEffect(() => {
    latest.current = () => {
      const moment = guideMoment(player);
      if (!session.view || session.working || session.problem || session.view.failure ||
        JSON.stringify(moment) === JSON.stringify(lesson.moment ?? initial.current)) return;
      void session.save({ version: session.view.version, moment, recall: lesson.recall });
    };
  });
  useEffect(() => {
    if (active) return () => latest.current();
  }, [active]);
}

export default function GuideReader(props: Props) {
  const { active, header, lesson, session, scope, onGuideDraft } = props;
  const { view, working, pending, problem, start } = session;
  const [player, dispatch] = useReducer(reduce, lesson, value => resumeGuide(value, matchMedia('(prefers-reduced-motion: reduce)').matches));
  const [speed, setSpeed] = useState<GuideSpeed>(1);
  const [muted, setMuted] = useState(false);
  const [captions, setCaptions] = useState(true);
  const [panel, setPanel] = useState<Panel | null>(null);
  const [evidence, setEvidence] = useState<string>();
  const [answer, setAnswer] = useState<GuideExchange>();
  const [target, setTarget] = useState<string>();
  const reader = useRef<HTMLDivElement>(null);
  const caption = useRef<HTMLDivElement>(null);
  const sent = useRef<{ requestId: string; draftKey: string } | null>(null);
  const { voice, unavailable, narration } = useGuidePlayback(player, dispatch, active, speed, muted);
  useBookmark(props, player);

  const { scene, index, parent, reducedMotion } = player;
  const { cue, prediction, feedback, end } = guideFrame(player, voice);
  const chapterIndex = lesson.chapters.findIndex(item => item.key === scene.key);
  const following = lesson.chapters[chapterIndex + 1];
  const detour = parent && lesson.exchanges.find(item => item.scene?.key === scene.key);
  const next = end ? parent ? 'Back to frame' : following ? 'Next chapter' : 'Finish' : undefined;
  const failure = problem ?? (!working && view?.failure);
  const counts = useMemo(() => {
    const result = new Map<string, number>();
    for (const { moment } of lesson.exchanges) {
      if (moment.scene === scene.key && moment.selected) result.set(moment.selected, (result.get(moment.selected) ?? 0) + 1);
    }
    return result;
  }, [scene.key, lesson.exchanges]);

  useEffect(() => {
    if (active && !panel && (document.activeElement === document.body || reader.current?.contains(document.activeElement))) {
      reader.current?.focus({ preventScroll: true });
    }
  }, [active, panel, scene.key, feedback]);
  useLayoutEffect(() => {
    if (active && !panel && (prediction || feedback || index > 0)) {
      caption.current?.scrollIntoView({ block: 'nearest' });
    }
  }, [active, panel, cue, prediction, feedback, index, narration.translated]);
  useEffect(() => {
    if (!target || working) return;
    const ready = lesson.scenes.find(item => item.key === target);
    if (active && ready) {
      dispatch({ type: 'jump', player: startScene(ready, reducedMotion) });
      setAnswer(undefined);
      setPanel(null);
    }
    setTarget(undefined);
  }, [active, lesson.scenes, target, working, reducedMotion]);
  useEffect(() => {
    const submission = sent.current;
    if (!submission) return;
    const exchange = lesson.exchanges.find(item => item.id === submission.requestId);
    if (!exchange) return;
    sent.current = null;
    if (getCached<string>(submission.draftKey)?.trim() === exchange.question) forgetCached(submission.draftKey);
    if (!active || player.waitingFor !== exchange.id) return;
    dispatch({ type: 'reply', exchange });
    setAnswer(exchange);
    if (exchange.scene) setPanel(null);
  }, [active, lesson.exchanges, player.waitingFor]);

  const show = (value: Panel | null) => {
    setTarget(undefined);
    setPanel(value);
    if (value === 'Evidence') setEvidence(player.anchor.source ?? cue.sources[0]);
    dispatch({ type: 'pause', reason: value === 'Evidence' ? 'evidence' : value ? 'drawer' : 'user' });
  };
  const source = (id: string) => {
    show('Evidence');
    setEvidence(id);
  };
  const select = (anchor: GuidePlayer['anchor']) => {
    setTarget(undefined);
    dispatch({ type: 'select', anchor });
    setAnswer(undefined);
    setPanel('Ask');
  };
  const jump = (moment: GuideMoment, exchange?: GuideExchange) => {
    setTarget(undefined);
    dispatch({ type: 'jump', player: resumeGuide({ ...lesson, moment }, reducedMotion) });
    setAnswer(exchange);
    setPanel(exchange ? 'Ask' : null);
  };
  const chapter = (key: string) => {
    const ready = lesson.scenes.find(item => item.key === key);
    if (ready) {
      if (key === scene.key) return show(null);
      return jump({ scene: key, cue: ready.cues[0].id, progress: 0 });
    }
    if (!view || working) return;
    setTarget(key);
    dispatch({ type: 'pause', reason: 'drawer' });
    start({ action: 'teach', chapter: key, requestId: crypto.randomUUID(), version: view.version });
  };
  const ask = (question: string, draftKey: string) => {
    if (working || !view) return;
    const requestId = crypto.randomUUID();
    sent.current = { requestId, draftKey };
    dispatch({ type: 'ask', requestId });
    start({ action: 'ask', requestId, version: view.version, moment: guideMoment(player), thread: answer?.thread ?? detour?.thread, question });
  };
  const move = (event: GuideEvent) => {
    setTarget(undefined);
    setPanel(null);
    setAnswer(undefined);
    dispatch(event);
  };
  const back = () => {
    if (panel) return show(null);
    if (parent) {
      setAnswer(undefined);
      dispatch({ type: 'jump', player: { ...parent, paused: 'restored', reducedMotion } });
    }
  };
  const step = (direction: -1 | 1) => move({ type: 'step', direction });
  const replay = () => move({ type: 'replay' });
  const togglePlay = () => {
    if (player.paused === null || player.replay) return move({ type: 'pause', reason: 'user' });
    if (prediction) return;
    if (end) {
      if (parent) return back();
      if (following) return chapter(following.key);
      return show('Recall');
    }
    if (reducedMotion) return step(1);
    move({ type: 'play' });
  };
  const toggleVoice = () => { if (!unavailable && !reducedMotion) setMuted(value => !value); };
  const toggleCaptions = () => { if (voice) setCaptions(value => !value); };
  const keyboard = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.metaKey || event.ctrlKey || event.altKey || !active || event.defaultPrevented) return;
    const element = event.target as HTMLElement;
    if (element.closest('input,textarea,select,[contenteditable=true]') || reader.current?.querySelector(':popover-open')) return;
    if (event.key === 'Escape' && (panel || parent)) back();
    else if (event.key === ' ' && !element.closest('button')) togglePlay();
    else if (event.key === 'ArrowLeft' && index > 0) step(-1);
    else if (event.key === 'ArrowRight' && !prediction && !end) step(1);
    else if (event.key.toLowerCase() === 'r') replay();
    else if (event.key.toLowerCase() === 'm') toggleVoice();
    else if (event.key.toLowerCase() === 'c') toggleCaptions();
    else if (event.key === '?') show('Ask');
    else return;
    event.preventDefault();
    event.stopPropagation();
  };

  return <div ref={reader} className="pg-reader" tabIndex={-1} onKeyDown={keyboard}>
    {header(<GuideTabs panel={panel} count={lesson.exchanges.length} show={show} />)}
    {failure ? <div className="pg-status" role="alert">{failure}
      <button type="button" className="pg-link" onClick={() => problem ? void session.read() : show(pending?.action === 'ask' ? 'Ask' : 'Map')}>
        {problem ? 'Refresh' : pending?.action === 'ask' ? 'Review question' : 'Choose chapter'}</button>
    </div> : working && <div className="pg-status" role="status"><LoaderCircle className="pg-spin" />
      {view?.running ? pending?.action === 'ask' ? 'Working through your question…' : 'Preparing the walkthrough…' : 'Saving…'}
      {view?.running && !session.sending && <button type="button" className="pg-link" onClick={session.stop}>Stop</button>}
    </div>}
    <div className="pg-body">
      <div className="pg-main">
        <div className="pg-stage" key={scene.key}>
          <div className="pg-title">
            <div className="pg-inline">
              <span>{parent ? 'Closer look' : 'Chapter ' + (chapterIndex + 1) + ' of ' + lesson.chapters.length} · Idea {index + 1} of {scene.cues.length}</span>
              {parent ? <button type="button" className="pg-link" onClick={back}><ArrowLeft />Back to frame</button>
                : <button type="button" className="pg-link" onClick={() => show('Map')}>Chapter map <ChevronRight /></button>}
            </div>
            <h2>{scene.title}</h2>
            {detour && <p>{end ? detour.answer : detour.question}</p>}
          </div>
          <div className="pg-board"><GuideDiagram player={player} voice={voice} counts={counts} onSelect={selected => select({ selected })} /></div>
          <div ref={caption} className="pg-caption" data-basis={cue.basis}>
            <div className="pg-inline">
              <strong><Sparkles />{basis[cue.basis]}</strong>
              {cue.sources.map(id => lesson.evidence.find(item => item.id === id)).map(item => item &&
                <button className="pg-link" key={item.id} type="button" onClick={() => source(item.id)} title={item.path}>
                  <FileCode2 /><span>{sourceLabel(item)}</span></button>)}
            </div>
            {(captions || !voice || player.paused !== null) && <button type="button" className="pg-caption-text" title="Ask about this explanation"
              onClick={() => select({})}>{narration.translated ? <>
                <span lang={narration.language}>{narration.translated}</span>
                <span className="pg-original">{cue.caption}</span>
              </> : cue.caption}</button>}
            {prediction && <div className="pg-predict">
              <strong>{prediction.question}</strong>
              <div className="pg-chips">{prediction.choices.map(option =>
                <button type="button" key={option.id} onClick={() => move({ type: 'predict', choice: option.id })}>{option.label}</button>)}</div>
            </div>}
            {feedback && <div className="pg-predict" role="status"><strong>{player.choices.get(cue.id) === cue.predict?.expected ? 'That’s right' : 'Look again'}</strong>{feedback}</div>}
          </div>
        </div>
        <GuideTransport player={player} speed={speed} voice={voice} narration={narration} captions={captions} next={next}
          gate={!!prediction && !player.replay} togglePlay={togglePlay} step={step} replay={replay} ask={() => show('Ask')}
          toggleVoice={toggleVoice} toggleCaptions={toggleCaptions} toggleMotion={() => dispatch({ type: 'motion', reduced: !reducedMotion })} setSpeed={setSpeed} />
      </div>
      {panel && <GuidePanels panel={panel} finished={end && !parent && !following} session={session} scope={scope} lesson={lesson} moment={guideMoment(player)} answer={answer}
        evidence={evidence} onGuideDraft={onGuideDraft} show={show} source={source} askLine={(source, line) => select({ source, line })}
        chapter={chapter} jump={jump} ask={ask} />}
    </div>
  </div>;
}
