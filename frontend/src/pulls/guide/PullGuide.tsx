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
import { ArrowLeft, BookOpen, CircleAlert, GraduationCap, LoaderCircle, PanelLeft, RefreshCw } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import { Tile } from '../agent-review/parts';
import type { PendingReviewCommentChange } from '../ReviewDrafts';
import type { GuideSubject, GuideView } from './contracts';
import GuideReader from './GuideReader';
import { useGuideSession } from './useGuideSession';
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
  const description = changed ? 'Changed since your last visit' : view?.running ? 'Preparing a lesson…'
    : lesson ? (chapter < 0 ? 'Return to your walkthrough' : `Resume at chapter ${chapter + 1} of ${lesson.chapters.length}`) : 'Follow the change, ask questions and check your understanding';
  return <div className="sm-row is-start">
    <Tile tone="neutral" size="lg"><GraduationCap size={17} aria-hidden="true" /></Tile>
    <div className="sm-start__txt">
      <div className="sm-start__name"><span>Guide me</span></div>
      <span className="sm-small sm-muted">{description}</span>
      {lesson?.recall && <details className="pg-summary"><summary>{changed ? 'Previous Recall · recheck' : 'Recall'}</summary>
        <div>{lesson.recall}</div></details>}
    </div>
    <Button type="button" size="sm" variant="outline" className="sm-btn is-lg" disabled={!active} onClick={onOpen}>
      {changed ? 'Revisit guide' : lesson ? 'Resume guide' : view?.running ? 'Open guide' : 'Guide me'}
    </Button>
  </div>;
}

type Props = SubjectProps & {
  scope: string;
  beside: boolean;
  onToggleReview?: () => void;
  onClose: () => void;
  onGuideDraft?: PendingReviewCommentChange;
};

export default function PullGuide({ subject, scope, beside, onToggleReview, onClose, active, onGuideDraft }: Props) {
  const session = useGuideSession(subject, active);
  const { view, working, problem, read, stop, start } = session;
  const lesson = view?.lesson;
  const failure = problem ?? (!working && view?.failure);
  const header = (actions?: ReactNode) => <header className="pg-head">
    <button type="button" className="pg-icon" title="Back to Summary" aria-label="Back to Summary" onClick={onClose}><ArrowLeft size={16} /></button>
    <strong className="pg-brand"><GraduationCap size={18} />Guide me</strong>
    <div className="pg-head__actions">{actions}</div>
    {onToggleReview && <button type="button" aria-pressed={beside} className="pg-icon pg-split" onClick={onToggleReview}
      aria-label={beside ? 'Hide review' : 'Show review alongside'} title={beside ? 'Hide review' : 'Show review alongside'}><PanelLeft size={15} /></button>}
  </header>;
  const open = () => start({ action: 'open', requestId: crypto.randomUUID(), version: view?.version ?? 0 });
  return <section className={`pg${beside ? ' pg--split' : ''}`} aria-label="PR Guide">
    {lesson && !stale(view, subject)
      ? <GuideReader key={lesson.head + lesson.base} session={session} lesson={lesson} header={header} active={active}
        scope={scope + ':' + lesson.base} onGuideDraft={onGuideDraft} />
      : <>
        {header()}
        <div className="pg-intro">
          <div>
            {working || (!view && !failure) ? <LoaderCircle className="pg-spin" size={26} /> : failure ? <CircleAlert size={24} /> : <BookOpen size={24} />}
            <h2>{working || (!view && !failure) ? 'Preparing the first scene…' : failure ? 'Couldn’t open the guide'
              : lesson ? 'The change has moved on' : 'Start a walkthrough'}</h2>
            {failure && <p role="alert">{failure}</p>}
            {lesson && <><p>From <code>{lesson.head.slice(0, 7)}</code> · Recheck these conclusions against the current revision.</p>
              <blockquote>{lesson.recall || lesson.question}</blockquote>
              {lesson.notes.length > 0 && <details><summary>Previous private notes ({lesson.notes.length})</summary>
                {lesson.notes.map((note, i) => <p key={i}>{note.text}</p>)}</details>}</>}
            {working && <p>Reading the proposal, code and tests. You can leave Summary while the guide is prepared.</p>}
            {view?.running && !session.sending && <Button type="button" variant="outline" size="sm" onClick={stop}>Stop</Button>}
            {!working && (problem || view) && <Button type="button" size="sm" onClick={problem ? () => { void read(); } : open}>
              {failure && <RefreshCw size={13} />}{failure ? 'Try again' : lesson ? 'Guide me through this revision' : 'Guide me'}</Button>}
          </div>
        </div>
      </>}
  </section>;
}
