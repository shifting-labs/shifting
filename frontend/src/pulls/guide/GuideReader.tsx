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
import { LoaderCircle } from 'lucide-react';
import { useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState, type KeyboardEvent } from 'react';
import { dropFiles } from '../../assistant/MessageFiles';
import { forgetCached, getCached } from '../../dataCache';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideExchange, GuideLesson, GuideMoment } from './contracts';
import GuideAsk, { type Question } from './GuideAsk';
import GuideBook, { useDesk } from './GuideBook';
import GuideCover, { type GuideWork } from './GuideCover';
import GuideFooter, { type GuideSpeed, type PageMark } from './GuideFooter';
import { BeforePage, ChapterFigure, ChapterText, CloserLook, ContentsPage, NotesPage, QuestionsPage, RecallPage, SourcePage, SourcesPage, type Reading } from './GuidePages';
import { chapterAt, chapterPage, detourOf, guidePages, placeName, placeOf, spreadOf, turnTo } from './pages';
import { guideFrame, guideMoment, guidePlayer, resumeGuide, startScene, type GuideEvent, type GuidePlayer } from './player';
import { useGuidePlayback } from './useGuidePlayback';
import type { GuideSession } from './useGuideSession';

type Props = {
  session: GuideSession;
  lesson: GuideLesson;
  work: GuideWork;
  workspaceId: string;
  scope: string;
  /** The pull request has newer commits than this guide, which can still be read. */
  closed: boolean;
  /** Opened to go on reading, so past the cover. */
  resumed: boolean;
  active: boolean;
  onGuideDraft?: PendingReviewCommentChange;
};

function reduce(player: GuidePlayer, event: GuideEvent | { type: 'jump'; player: GuidePlayer }) {
  return event.type === 'jump' ? event.player : guidePlayer(player, event);
}

/** The chapter under any closer looks. */
function chapterPlayer(player: GuidePlayer): GuidePlayer {
  return player.parent ? chapterPlayer(player.parent) : player;
}

const rested = (player: GuidePlayer): GuidePlayer => ({ ...player, paused: 'restored', replay: undefined, waitingFor: undefined });

// Remember only the playhead and the last explicitly saved Recall when leaving the reader.
function useBookmark({ active, closed, session, lesson }: Props, player: GuidePlayer) {
  const latest = useRef<() => void>(() => {});
  const initial = useRef(guideMoment(player));
  useLayoutEffect(() => {
    latest.current = () => {
      const moment = guideMoment(player);
      if (closed || !session.view || session.working || session.problem || session.view.failure ||
        JSON.stringify(moment) === JSON.stringify(lesson.moment ?? initial.current)) return;
      void session.save({ version: session.view.version, moment, recall: lesson.recall });
    };
  });
  useEffect(() => {
    if (active) return () => latest.current();
  }, [active]);
}

export default function GuideReader(props: Props) {
  const { active, closed, lesson, resumed, session, scope, work, workspaceId, onGuideDraft } = props;
  const { view, working, pending, problem, start } = session;
  const [player, dispatch] = useReducer(reduce, lesson, value => resumeGuide(value, matchMedia('(prefers-reduced-motion: reduce)').matches));
  // Each chapter keeps its place while the reader is on other pages.
  const [kept, setKept] = useState<ReadonlyMap<string, GuidePlayer>>(new Map());
  const [page, setPage] = useState(() => lesson.moment ? placeOf(lesson, lesson.moment).page : resumed ? 2 : 1);
  const [seen, setSeen] = useState<ReadonlySet<number>>(() => new Set([1, spreadOf(page) * 2, spreadOf(page) * 2 + 1]));
  const [speed, setSpeed] = useState<GuideSpeed>(1);
  const [asking, setAsking] = useState(false);
  const [answer, setAnswer] = useState<GuideExchange>();
  const [source, setSource] = useState(lesson.moment?.source);
  const [news, setNews] = useState<{ text: string; page: number } | null>(null);
  const reader = useRef<HTMLDivElement>(null);
  const sent = useRef<{ requestId: string; question: Question } | null>(null);
  const listening = useRef(false);
  const written = useRef(new Set(lesson.scenes.map(scene => scene.key)));
  const { desk, size, single } = useDesk();
  const { voice, narration } = useGuidePlayback(player, dispatch, active, speed);
  useBookmark(props, player);

  const { reducedMotion } = player;
  const pages = guidePages(lesson.chapters.length);
  const chapter = chapterAt(page, lesson.chapters.length);
  const scene = lesson.scenes.find(item => item.key === lesson.chapters[chapter]?.key);
  const base = chapterPlayer(player);
  const { prediction } = guideFrame(player, voice);
  const playing = player.paused === null || !!player.replay;
  const failure = working ? null : view?.failure ?? null;
  const taught = pending?.action === 'teach' ? pending.chapter : null;
  const question = pending?.action === 'ask' ? pending.question : null;
  const answering = working && question !== null;
  const detour = player.parent && detourOf(lesson, player.scene.key);

  const counts = useMemo(() => {
    const result = new Map<string, number>();
    for (const { moment } of lesson.exchanges) {
      if (moment.scene === base.scene.key && moment.selected) result.set(moment.selected, (result.get(moment.selected) ?? 0) + 1);
    }
    return result;
  }, [base.scene.key, lesson.exchanges]);

  /** Puts another chapter in the reader's hands, where they left it, and keeps the place of the one they had. */
  const take = (next: GuidePlayer) => {
    setKept(now => new Map(now).set(base.scene.key, rested(base)));
    dispatch({ type: 'jump', player: { ...next, reducedMotion } });
  };
  const turn = (to: number) => {
    const next = Math.max(1, Math.min(pages.last, to));
    setPage(next);
    setSeen(now => {
      const spread = spreadOf(next) * 2;
      return new Set([...now, ...(single ? [next] : [spread, spread + 1])]);
    });
    setAsking(false);
    setNews(now => now && (single ? now.page === next : spreadOf(now.page) === spreadOf(next)) ? null : now);
    // A closer look folds in with its page, and a chapter waits where it is.
    if (player.parent) dispatch({ type: 'jump', player: rested(base) });
    else dispatch({ type: 'pause', reason: 'user' });
  };
  // The chapter in view is the one that is played, also when it has just been written.
  useEffect(() => {
    if (!scene || base.scene.key === scene.key) return;
    take(kept.get(scene.key) ?? startScene(scene));
  });
  useEffect(() => {
    for (const { key } of lesson.scenes) {
      if (written.current.has(key)) continue;
      written.current.add(key);
      const at = chapterPage(lesson.chapters.findIndex(item => item.key === key));
      if (spreadOf(at) !== spreadOf(page)) setNews({ text: `Page ${at} is ready`, page: at });
    }
  }, [lesson, page]);
  useEffect(() => {
    if (active && !asking && (document.activeElement === document.body || desk.current?.contains(document.activeElement))) reader.current?.focus({ preventScroll: true });
  }, [active, asking, desk, page, player.scene.key]);

  // An answer unfolds or shows where it was asked. After the reader moved on, it waits with the other questions.
  useEffect(() => {
    const submission = sent.current;
    const exchange = submission && lesson.exchanges.find(item => item.id === submission.requestId);
    if (!submission || !exchange) return;
    sent.current = null;
    const { draftKey, files, text } = submission.question;
    if (getCached<string>(draftKey)?.trim() === text) forgetCached(draftKey);
    dropFiles(files);
    if (!active || player.waitingFor !== exchange.id) return setNews({ text: `Your answer is on page ${pages.questions}`, page: pages.questions });
    dispatch({ type: 'reply', exchange });
    setAnswer(exchange);
    if (exchange.scene) setAsking(false);
  }, [active, lesson.exchanges, pages.questions, player.waitingFor]);

  // Listening reads on into the next written chapter and stops at the end, at a question, or with any other pause.
  const readOn = useRef<() => void>(() => {});
  useLayoutEffect(() => {
    readOn.current = () => {
      const next = lesson.chapters[chapter + 1];
      const following = player.paused === 'end' && !player.parent && chapter >= 0 && next ? lesson.scenes.find(item => item.key === next.key) : undefined;
      listening.current = following !== undefined;
      if (!following) return;
      turn(chapterPage(chapter + 1));
      take(startScene(following));
      dispatch({ type: 'play' });
    };
  });
  useEffect(() => {
    if (player.paused !== null && listening.current) readOn.current();
  }, [player.paused]);

  const openAsk = (anchor: Pick<GuideMoment, 'selected' | 'source' | 'line'> = {}) => {
    if (closed) return;
    if (!answering) {
      dispatch({ type: 'select', anchor });
      setAnswer(undefined);
    }
    setAsking(true);
  };
  const ask = (next: Question) => {
    if (working || !view) return;
    const requestId = crypto.randomUUID();
    sent.current = { requestId, question: next };
    dispatch({ type: 'ask', requestId });
    start({ action: 'ask', requestId, version: view.version, moment: guideMoment(player), thread: answer?.thread ?? detour?.thread, question: next.text },
      next.files.map(({ id, title }) => ({ id, title })));
  };
  const write = (key: string) => {
    if (working || !view) return;
    dispatch({ type: 'pause', reason: 'drawer' });
    start({ action: 'teach', chapter: key, requestId: crypto.randomUUID(), version: view.version });
  };
  const jump = (moment: GuideMoment) => {
    turn(placeOf(lesson, moment).page);
    if (moment.source !== undefined) setSource(moment.source);
    take(resumeGuide({ ...lesson, moment }, reducedMotion));
  };
  const unfold = ({ scene: closer, moment }: GuideExchange) => {
    if (!closer) return;
    jump(moment);
    dispatch({ type: 'jump', player: { ...startScene(closer, reducedMotion), parent: resumeGuide({ ...lesson, moment }, reducedMotion) } });
  };
  const foldIn = () => { if (player.parent) dispatch({ type: 'jump', player: { ...rested(player.parent), reducedMotion } }); };
  const listen = () => {
    if (playing) return dispatch({ type: 'pause', reason: 'user' });
    if (prediction && !player.parent) return turn(chapterPage(chapter));
    const ended = player.progress === 1 && player.index === player.scene.cues.length - 1;
    if (reducedMotion) return ended && chapter >= 0 && !player.parent && chapter + 1 < lesson.chapters.length ? turn(chapterPage(chapter + 1)) : dispatch({ type: 'step', direction: 1 });
    listening.current = true;
    if (chapter < 0 && !player.parent) turn(chapterPage(Math.max(0, lesson.chapters.findIndex(item => item.key === base.scene.key))));
    dispatch({ type: ended ? 'replay' : 'play' });
  };
  const step = (direction: -1 | 1) => turn(turnTo(page, direction, pages.last, single));
  const back = () => { if (asking) setAsking(false); else if (player.parent) foldIn(); else return false; return true; };
  const keyboard = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.metaKey || event.ctrlKey || event.altKey || !active || event.defaultPrevented) return;
    const element = event.target as HTMLElement;
    if (element.closest('input,textarea,select,[contenteditable=true]') || reader.current?.querySelector(':popover-open')) return;
    const button = element.closest('button');
    if (event.key === 'Escape') { if (!back()) return; }
    else if (event.key === ' ' && !button) listen();
    else if (event.key === 'ArrowLeft') { if (player.parent) foldIn(); else step(-1); }
    else if (event.key === 'ArrowRight') step(1);
    else if (event.key === 'ArrowUp' && (chapter >= 0 || player.parent)) dispatch({ type: 'idea', index: player.index - 1 });
    else if (event.key === 'ArrowDown' && (chapter >= 0 || player.parent)) dispatch({ type: 'idea', index: player.index + 1 });
    else if (event.key.toLowerCase() === 'r' && (chapter >= 0 || player.parent)) dispatch({ type: 'replay' });
    else if (event.key === '?') openAsk();
    else return;
    event.preventDefault();
    event.stopPropagation();
  };

  const reading: Reading = {
    lesson, closed, voice, subject: `${work.repo} #${work.number}`, translate: narration.translate, language: narration.language,
    openPage: turn, jump, ask: openAsk,
    openSource: id => { setSource(id); turn(single ? pages.source : pages.sources); },
    toIdea: index => dispatch({ type: 'idea', index }),
    predict: (index, choice) => { dispatch({ type: 'idea', index }); dispatch({ type: 'predict', choice }); },
  };
  const save = async (memory: Omit<Parameters<GuideSession['save']>[0], 'version'>) => {
    if (!view || working || closed) return false;
    return !!(await session.save({ version: view.version, moment: guideMoment(player), ...memory }))?.lesson;
  };
  const chapterState = (key: string) => lesson.scenes.some(item => item.key === key) ? 'ready' as const : taught !== key ? 'unwritten' as const
    : working ? 'writing' as const : failure !== null || problem !== null ? 'failed' as const : 'unwritten' as const;
  const playerOf = (key: string) => {
    if (base.scene.key === key) return base;
    const item = lesson.scenes.find(each => each.key === key);
    return item ? kept.get(key) ?? startScene(item, reducedMotion) : null;
  };
  const stop = view?.running && !session.sending ? session.stop : undefined;
  const chapterPages = lesson.chapters.flatMap(({ key }, index) => {
    const shared = () => ({ reading, chapter: index, player: playerOf(key), counts: base.scene.key === key ? counts : new Map<string, number>() });
    return [
      () => <ChapterText {...shared()} state={chapterState(key)} failure={problem ?? failure} waiting={working} onWrite={() => write(key)} onStop={stop} />,
      () => <ChapterFigure {...shared()} writing={chapterState(key) === 'writing'} />,
    ];
  });
  const moment = guideMoment(player);
  const keep = detour && !closed ? () => void save({ recall: [lesson.recall, detour.takeaway].filter(Boolean).join('\n\n') }) : undefined;
  const open = source ?? player.scene.cues[player.index].sources[0];
  const leaves = [
    () => <GuideCover work={work} lesson={lesson} state={{ kind: 'ready', started: [...seen].some(number => number > pages.cover), onStart: () => turn(pages.contents) }} />,
    () => <ContentsPage reading={reading} seen={seen} chapterState={chapterState} questions={lesson.exchanges.length} notes={lesson.notes.length} />,
    () => <BeforePage reading={reading} />,
    ...chapterPages,
    () => <SourcesPage reading={reading} open={open} />,
    () => <SourcePage reading={reading} open={open} line={player.anchor.source === open ? player.anchor.line : undefined} draftKey={scope} onGuideDraft={onGuideDraft} />,
    () => <QuestionsPage reading={reading} onAsk={closed ? undefined : () => openAsk()} onFold={unfold} />,
    () => <NotesPage reading={reading} moment={moment} scope={scope} busy={working} save={save} />,
    () => <RecallPage reading={reading} scope={scope} busy={working} save={save} />,
  ];
  const label = (at: number) => {
    const index = chapterAt(at, lesson.chapters.length);
    return index >= 0 ? lesson.chapters[index].title : at === pages.cover ? 'Cover' : at === pages.contents ? 'Contents' : at === pages.before ? 'Before you read'
      : at <= pages.source ? 'Sources' : at === pages.questions ? 'Questions' : at === pages.notes ? 'Your notes' : 'What to keep';
  };
  const marks: PageMark[] = leaves.map((_, index) => ({
    page: index + 1, label: label(index + 1), seen: seen.has(index + 1), current: single ? page === index + 1 : spreadOf(page) === spreadOf(index + 1),
  }));
  const taughtPage = taught === null ? null : chapterPage(lesson.chapters.findIndex(item => item.key === taught));
  const elsewhere = taughtPage !== null && spreadOf(taughtPage) !== spreadOf(page);
  const askFailure = !working && pending?.action === 'ask' ? problem ?? failure : null;
  const note = askFailure !== null && !asking ? { text: 'Your question wasn’t answered', open: () => setAsking(true) }
    : elsewhere && taught !== null && chapterState(taught) === 'writing' ? { text: `Writing page ${taughtPage}…`, open: () => turn(taughtPage) }
      : elsewhere && taught !== null && chapterState(taught) === 'failed' ? { text: `Page ${taughtPage} couldn’t be written`, open: () => turn(taughtPage) }
        : news && { text: news.text, open: () => turn(news.page) };
  const at = `Idea ${player.index + 1} of ${player.scene.cues.length}`;
  const status = answering && !asking ? 'Working through your question…' : player.parent ? `Closer look, ${at.toLowerCase()}` : chapter < 0 || !scene ? null
    : prediction ? `Make your call on page ${chapterPage(chapter)}` : at;

  return <div ref={reader} className="pg-reader" tabIndex={-1} onKeyDown={keyboard}>
    {problem !== null && pending?.action !== 'ask' && pending?.action !== 'teach' && <div className="pg-status is-alert" role="alert">{problem}
      <button type="button" className="pg-link" onClick={() => void session.read()}>Refresh</button></div>}
    {working && !pending && view?.running && <div className="pg-status" role="status"><LoaderCircle className="pg-spin" />The guide is still working on the last step.
      {stop && <button type="button" className="pg-link" onClick={stop}>Stop</button>}</div>}
    <div ref={desk} className="pg-desk">
      <GuideBook pages={leaves} page={page} still={reducedMotion} size={size} single={single} open onTurn={step}
        fold={detour && <CloserLook reading={reading} player={player} exchange={detour} page={player.parent?.parent ? null : placeOf(lesson, detour.moment).page}
          kept={lesson.recall.includes(detour.takeaway)} onBack={foldIn} onKeep={working ? undefined : keep} />} />
      {asking && <GuideAsk key={draftId(scope, player, answer?.id)} place={moment.source ? placeOf(lesson, moment).name : placeName(placeOf(lesson, moment))} draftKey={draftId(scope, player, answer?.id)} workspaceId={workspaceId}
        asking={answering ? question : null} held={working && !answering ? 'Send when the guide has finished its last step' : null} stoppable={stop !== undefined}
        answer={answer} failure={askFailure} answerPage={pages.questions} onAsk={ask} onStop={() => { sent.current = null; session.stop(); }}
        onShowAnswer={() => turn(pages.questions)} onClose={() => setAsking(false)} />}
    </div>
    <GuideFooter marks={marks} page={player.parent && single ? 'Closer look' : `${page} of ${pages.last}`} single={single} onPage={turn}
      onTurn={direction => { if (player.parent && direction < 0) foldIn(); else step(direction); }} onContents={() => turn(pages.contents)}
      onAsk={closed ? undefined : () => asking ? setAsking(false) : openAsk(player.anchor)}
      reading={{ narration, speed, setSpeed, still: reducedMotion, toggleStill: () => dispatch({ type: 'motion', reduced: !reducedMotion }), playing, onListen: listen,
        canListen: chapter < 0 || scene !== undefined, status, news: note?.text ?? null, onNews: () => note?.open() }} />
  </div>;
}

/** Words for one place wait there, and a follow-up's with the answer they follow. */
function draftId(scope: string, player: GuidePlayer, answer?: string) {
  const { scene, cue, selected, source, line } = guideMoment(player);
  return 'guide-entry:' + JSON.stringify([scope, 'ask', scene, cue, selected, source, line, answer]);
}
