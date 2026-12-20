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
import { shortSha } from '@shifting/ui/displayText';
import { ArrowLeft, GraduationCap, PanelLeft } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import type { DiffFileDto } from '../../types';
import { Tile } from '../agent-review/parts';
import { usePullRequestBridge } from '../PullRequestWorkspace';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideLesson, GuideSubject, GuideView } from './contracts';
import GuideBook, { useDesk } from './GuideBook';
import GuideCover, { KeptBefore, LastGuide, type CoverState, type GuideWork } from './GuideCover';
import GuideFooter from './GuideFooter';
import GuideReader from './GuideReader';
import { useGuideSession, type GuideSession } from './useGuideSession';
import './guide.css';

type SubjectProps = { subject: GuideSubject; active: boolean };

function stale(view: GuideView, subject: GuideSubject) {
  return !!view.lesson && (view.version === 0 || view.lesson.head !== subject.head);
}

export function GuideRow({ subject, active, onOpen }: SubjectProps & { onOpen: () => void }) {
  const [view, setView] = useState<GuideView | null>(null);
  useEffect(() => {
    if (!active || !window.bridge.getGuide) return;
    let here = true;
    void window.bridge.getGuide(subject).then(value => { if (here) setView(value); }, () => {});
    return () => { here = false; };
  }, [active, subject]);
  const lesson = view?.lesson;
  const changed = view && stale(view, subject);
  const chapter = lesson?.chapters.findIndex(item => item.key === lesson.moment?.scene) ?? -1;
  const description = changed ? 'Changed since your last visit' : view?.running ? 'Writing the guide…'
    : lesson ? (chapter < 0 ? 'Return to your guide' : `Resume at chapter ${chapter + 1} of ${lesson.chapters.length}`) : 'Read how the change works, ask questions and check your understanding';
  return <div className="sm-row is-start">
    <Tile tone="neutral" size="lg"><GraduationCap size={17} aria-hidden="true" /></Tile>
    <div className="sm-start__txt">
      <div className="sm-start__name"><span>Guide me</span></div>
      <span className="sm-small sm-muted">{description}</span>
      {lesson?.recall && <details className="pg-summary"><summary>{changed ? 'What you kept · check it again' : 'What you kept'}</summary>
        <div>{lesson.recall}</div></details>}
    </div>
    <Button type="button" size="sm" variant="outline" className="sm-btn is-lg" disabled={!active} onClick={onOpen}>
      {changed ? 'Revisit guide' : lesson ? 'Resume guide' : view?.running ? 'Open guide' : 'Guide me'}
    </Button>
  </div>;
}

/** The changed files as the last read stored them; a cover without them shows none. */
function useChangedFiles(repo: string, number: number, head: string): DiffFileDto[] | null {
  const bridge = usePullRequestBridge();
  const [files, setFiles] = useState<DiffFileDto[] | null>(null);
  useEffect(() => {
    let here = true;
    void Promise.resolve().then(() => bridge.fetchPrDiffFiles(repo, number)).then(found => { if (here) setFiles(found); }, () => {});
    return () => { here = false; };
  }, [bridge, repo, number, head]);
  return files;
}

/** The book while there is no guide to read: its cover, and the last guide beside it once the pull request has moved on. */
function ShutGuide({ session, subject, work, last, onRead }: { session: GuideSession; subject: GuideSubject; work: GuideWork; last: GuideLesson | null; onRead: () => void }) {
  const { view, working, problem, read, start, stop } = session;
  const { desk, size, single } = useDesk();
  const write = () => start({ action: 'open', requestId: crypto.randomUUID(), version: view?.version ?? 0 });
  const failure = problem ?? view?.failure ?? null;
  const state: CoverState = working ? { kind: 'writing', onStop: view?.running && !session.sending ? stop : undefined }
    : failure !== null ? { kind: 'failed', reason: failure, onRetry: problem !== null ? () => void read() : write }
      : view === null ? { kind: 'opening' } : last ? { kind: 'moved', head: subject.head, onWrite: write } : { kind: 'stopped', onWrite: write };
  const reread = working ? undefined : onRead;
  return <div className="pg-reader">
    <div ref={desk} className="pg-desk">
      <GuideBook page={1} still size={size} single={single} open={false} onTurn={() => {}} beside={last && !single && <LastGuide lesson={last} onRead={reread} />}
        pages={[() => <GuideCover work={work} lesson={null} state={state} kept={last && single ? <KeptBefore lesson={last} onRead={reread} /> : undefined} />, () => null]} />
    </div>
    <GuideFooter reading={null} marks={[]} page="Cover" single={single} />
  </div>;
}

type Props = SubjectProps & {
  scope: string;
  title: string | null;
  author: string | null;
  beside: boolean;
  onToggleReview?: () => void;
  onClose: () => void;
  onGuideDraft?: PendingReviewCommentChange;
};

export default function PullGuide({ subject, scope, title, author, beside, onToggleReview, onClose, active, onGuideDraft }: Props) {
  const session = useGuideSession(subject, active);
  const { view } = session;
  const lesson = view?.lesson ?? null;
  const older = !!view && stale(view, subject);
  // New commits leave the guide that is open where it is; it closes when its reader says so.
  const [reading, setReading] = useState<{ head: string; resumed: boolean } | null>(null);
  if (lesson && !older && reading?.head !== lesson.head) setReading({ head: lesson.head, resumed: false });
  const files = useChangedFiles(subject.repo, subject.number, subject.head);
  const work = useMemo<GuideWork>(() => ({ title: title ?? `${subject.repo} #${subject.number}`, repo: subject.repo, number: subject.number, author, files }), [author, files, subject, title]);
  const open = lesson !== null && (!older || reading?.head === lesson.head);
  return <section className={`pg${beside ? ' pg--split' : ''}`} aria-label="PR Guide">
    <header className="pg-head">
      <button type="button" className="pg-icon" title="Back to Summary" aria-label="Back to Summary" onClick={onClose}><ArrowLeft /></button>
      <strong className="pg-brand"><GraduationCap />Guide me</strong>
      <span className="pg-quiet pg-clip pg-head__title">{title}</span>
      <span className="pg-quiet pg-head__revision">{open && older ? 'Older revision' : 'Revision'} <code>{shortSha(open ? lesson.head : subject.head)}</code></span>
      {open && older && <Button type="button" size="sm" variant="outline" onClick={() => setReading(null)}>New commits</Button>}
      {onToggleReview && <button type="button" aria-pressed={beside} className="pg-icon" onClick={onToggleReview}
        aria-label={beside ? 'Hide review' : 'Show review alongside'} title={beside ? 'Hide review' : 'Show review alongside'}><PanelLeft /></button>}
    </header>
    {open
      ? <GuideReader key={lesson.head + lesson.base} session={session} lesson={lesson} work={work} workspaceId={subject.workspaceId} active={active} closed={older}
        resumed={reading?.resumed ?? false} scope={[scope, lesson.head, lesson.base].join(':')} onGuideDraft={onGuideDraft} />
      : <ShutGuide session={session} subject={subject} work={work} last={lesson} onRead={() => { if (lesson) setReading({ head: lesson.head, resumed: true }); }} />}
  </section>;
}
