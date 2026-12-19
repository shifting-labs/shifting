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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button } from '@shifting/ui/slate';
import MarkdownBody, { markdownBlocks } from '../pulls/MarkdownBody';
import { CardHeader } from '../pulls/PullOverview';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import type { AgendaTargetDto, DiffFileDto } from '../types';
import { Fold, FoldEnd, Folds } from './Folds';
import { routeOf, useStoredBrief } from './storedThreads';
import { useFold } from './foldState';

/** How many changed files show before the rest fold. */
const SHOWN_FILES = 3;

export type Where = { repo: string; number: number; workspaceId?: string; accountId?: number };

/** The scope a pull request's Markdown reads its host from. */
export function Scoped({ where, children }: { where: Pick<Where, 'workspaceId' | 'accountId'>; children: ReactNode }) {
  return where.workspaceId !== undefined ? <WorkspacePullRequestScope workspaceId={where.workspaceId}>{children}</WorkspacePullRequestScope>
    : <AccountPullRequestScope accountId={where.accountId}>{children}</AccountPullRequestScope>;
}

/** The talk a card keeps with agents about its item, as the Conversations fold shows it. */
export type Talk = { count: number; last: string | null; messages: ReactNode; open: () => void };

const whereOf = (target: AgendaTargetDto): Where | null => target.kind !== 'PULL' || target.repo === null || target.number === null ? null
  : { repo: target.repo, number: target.number, workspaceId: target.workspaceId ?? undefined, accountId: target.accountId ?? undefined };

/**
 * A pull request's long parts on its card, each a fold that opens in place: its description, the user's private conversations about it,
 * and its changed files. All of it is what a detail read stored; nothing here reaches the host.
 */
export function PullFolds({ item, target, talk }: { item: string; target: AgendaTargetDto; talk: Talk | null }) {
  const where = whereOf(target);
  return where === null ? null : <StoredFolds item={item} where={where} talk={talk} />;
}

function StoredFolds({ item, where, talk }: { item: string; where: Where; talk: Talk | null }) {
  const pull = useStoredPullRequest(where.repo, where.number, where.workspaceId, where.accountId);
  const brief = useStoredBrief(where.repo, where.number, where.workspaceId, where.accountId, pull?.updatedAt);
  const body = brief?.body.trim() ?? '';
  const files = brief?.changedFiles ?? null;
  const lines = pull !== null && pull.additions + pull.deletions > 0 ? pull : null;
  if (body === '' && (talk?.count ?? 0) === 0 && (files ?? 0) === 0) return null;
  return (
    <Folds>
      {body !== '' && (
        <Fold item={item} name="description" label="Description" hint={describe(body)}>
          {() => <Description item={item} where={where} body={body} author={pull?.author ?? null} avatarUrl={pull?.authorAvatarUrl ?? null} createdAt={pull?.createdAt ?? null} />}
        </Fold>
      )}
      {talk !== null && (
        <Fold item={item} name="talk" label="Conversations" count={talk.count} hint={talk.last ?? undefined}>
          {() => <div className="home-fold__talk">
            {talk.messages}
            <Button variant="ghost" size="sm" type="button" className="upfront-button home-fold__more" onClick={talk.open}>Continue</Button>
          </div>}
        </Fold>
      )}
      {files !== null && files > 0 && (
        <Fold item={item} name="files" label="Files" count={files}
          hint={lines === null ? undefined : <><span className="is-add">+{lines.additions}</span> <span className="is-del">−{lines.deletions}</span></>}>
          {() => <Files item={item} where={where} />}
        </Fold>
      )}
    </Folds>
  );
}

/** How long a description is, and what besides words it holds. */
export function describe(body: string): string {
  const blocks = markdownBlocks(body);
  const words = body.replace(/```[\s\S]*?```/g, ' ').split(/\s+/).filter(word => /\w/.test(word)).length;
  const tables = blocks.filter(block => block.kind === 'table').length;
  const images = (body.match(/!\[[^\]]*\]\(|<img\b/gi) ?? []).length;
  return [`${words} ${words === 1 ? 'word' : 'words'}`, ...tables > 0 ? [`${tables} ${tables === 1 ? 'table' : 'tables'}`] : [],
    ...images > 0 ? [`${images} ${images === 1 ? 'image' : 'images'}`] : []].join(' · ');
}

/** The description as its own page draws it; a long one leads with its sections, and folds from its end too. */
function Description({ item, where, body, author, avatarUrl, createdAt }: {
  item: string;
  where: Where;
  body: string;
  author: string | null;
  avatarUrl: string | null;
  createdAt: string | null;
}) {
  const box = useRef<HTMLDivElement>(null);
  const sections = markdownBlocks(body).filter(block => block.kind === 'heading' && block.level <= 3);
  // Each section's heading is found where it was drawn, so the description keeps the one Markdown renderer.
  const jump = (index: number) => box.current?.querySelectorAll('.markdown-body :is(h1, h2, h3)')[index]?.scrollIntoView({ block: 'start', behavior: 'smooth' });
  return (
    <div ref={box} className="home-fold__description">
      {sections.length >= 3 && (
        <nav className="home-fold__sections" aria-label="In this description">
          {sections.map((section, index) => (
            <button key={`${index}:${section.kind === 'heading' ? section.text : ''}`} type="button" onClick={() => jump(index)}>
              {section.kind === 'heading' ? section.text.replace(/[*_`]/g, '') : ''}
            </button>
          ))}
        </nav>
      )}
      <article className="pr-card pr-description">
        <CardHeader actor={author ?? 'Unknown author'} avatarUrl={avatarUrl} timestamp={createdAt} />
        <Scoped where={where}><MarkdownBody body={body} repository={where.repo} /></Scoped>
      </article>
      <FoldEnd item={item} name="description" label="Fold description" />
    </div>
  );
}

/** The changed files as the last diff read stored them, read only once the fold opens. */
export function Files({ item, where }: { item: string; where: Where }) {
  const [files, setFiles] = useState<DiffFileDto[] | null>();
  const [all, setAll] = useFold(item, 'files:all');
  useEffect(() => {
    let current = true;
    Promise.resolve().then(() => window.bridge.fetchPrDiffFiles(where.repo, where.number, undefined, undefined, routeOf(where.workspaceId, where.accountId)))
      .then(found => { if (current) setFiles(found); }, () => { if (current) setFiles(null); });
    return () => { current = false; };
  }, [where.repo, where.number, where.workspaceId, where.accountId]);
  if (files === undefined) return <p className="home-fold__note">Reading the files…</p>;
  if (files === null || files.length === 0) return <p className="home-fold__note">Open the pull request once to read its files.</p>;
  const shown = all ? files : files.slice(0, SHOWN_FILES);
  return (
    <ul className="home-files">
      {shown.map(file => (
        <li key={file.filename} title={file.filename}>
          <code>{file.filename}</code>
          {file.additions > 0 && <span className="is-add">+{file.additions}</span>}
          {file.deletions > 0 && <span className="is-del">−{file.deletions}</span>}
        </li>
      ))}
      {files.length > SHOWN_FILES && (
        <li><Button variant="ghost" size="sm" type="button" className="upfront-button home-fold__more" onClick={() => setAll(!all)}>
          {all ? 'Fewer files' : `${files.length - SHOWN_FILES} more ${files.length - SHOWN_FILES === 1 ? 'file' : 'files'}`}
        </Button></li>
      )}
    </ul>
  );
}
