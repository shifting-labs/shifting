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
import { useEffect, useState, type ReactNode } from 'react';
import { Button } from '@shifting/ui/slate';
import { fileName, isTestFile } from '../pulls/code-tests/codeModel';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import type { AgendaTargetDto, DiffFileDto } from '../types';
import { useFold } from './foldState';
import { routeOf } from './storedThreads';

/** How many changed files show before the rest fold. */
const SHOWN_FILES = 3;

export type Where = { repo: string; number: number; workspaceId?: string; accountId?: number };

/** Where a pull request a card is about lives, or nothing for anything else. */
export const whereOf = (target: AgendaTargetDto): Where | null => target.kind !== 'PULL' || target.repo === null || target.number === null ? null
  : { repo: target.repo, number: target.number, workspaceId: target.workspaceId ?? undefined, accountId: target.accountId ?? undefined };

/** The scope a pull request's Markdown reads its host from. */
export function Scoped({ where, children }: { where: Pick<Where, 'workspaceId' | 'accountId'>; children: ReactNode }) {
  return where.workspaceId !== undefined ? <WorkspacePullRequestScope workspaceId={where.workspaceId}>{children}</WorkspacePullRequestScope>
    : <AccountPullRequestScope accountId={where.accountId}>{children}</AccountPullRequestScope>;
}

/**
 * The changed files as the last diff read stored them: undefined while they are read, null when none are stored. It never reaches the
 * host; a new `version` reads them again.
 */
export function useStoredFiles(where: Where | null, version?: string): DiffFileDto[] | null | undefined {
  const [files, setFiles] = useState<DiffFileDto[] | null>();
  const { repo, number, workspaceId, accountId } = where ?? {};
  useEffect(() => {
    if (repo === undefined || number === undefined) return;
    let current = true;
    Promise.resolve().then(() => window.bridge.fetchPrDiffFiles(repo, number, undefined, undefined, routeOf(workspaceId, accountId)))
      .then(found => { if (current) setFiles(found); }, () => { if (current) setFiles(null); });
    return () => { current = false; };
  }, [repo, number, workspaceId, accountId, version]);
  return files;
}

/** The changed files as a reader takes them: what the change is about first, the largest first, then its tests. */
export function sortFiles(files: readonly DiffFileDto[]): { count: number; main: DiffFileDto[]; tests: DiffFileDto[] } {
  const size = (file: DiffFileDto) => file.additions + file.deletions;
  const tests = files.filter(file => isTestFile(file.filename));
  // A change to tests alone is about them.
  const main = (tests.length === files.length ? tests : files.filter(file => !tests.includes(file))).toSorted((left, right) => size(right) - size(left));
  return { count: files.length, main, tests: tests.length === files.length ? [] : tests };
}

/** Names files shown together by their own name; two that share one get their folder as well. */
export function ownNames(paths: readonly string[]): (path: string) => string {
  const names = paths.map(fileName);
  return path => names.filter(name => name === fileName(path)).length > 1 ? path.split('/').slice(-2).join('/') : fileName(path);
}

/** The changed files by their whole path, read only once a card shows them. */
export function Files({ item, where }: { item: string; where: Where }) {
  const files = useStoredFiles(where);
  const [all, setAll] = useFold(item, 'files:all');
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
