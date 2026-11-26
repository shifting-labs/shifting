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
import { useEffect, useState } from 'react';
import type { DiffFileDto, InlineReviewCommentDto, PullRequestRoute } from '../types';
import { REVIEW_DRAFT_CODE_MAX_CHARACTERS, REVIEW_DRAFT_CODE_MAX_LINES, type ReviewDraftCodeLine } from './agent-review/contracts';
import { commentedCodeLines } from './PullOverview';
import { usePullRequestRoute } from './PullRequestWorkspace';

export type ReviewCommentDiff = { files: readonly DiffFileDto[]; headSha: string | null };

export function useReviewCommentDiff(repo: string, number: number | undefined, revisionKey: string, routeOverride?: PullRequestRoute): ReviewCommentDiff | null {
  const screenRoute = usePullRequestRoute();
  const route = routeOverride ?? screenRoute;
  const key = JSON.stringify([route, repo, number, revisionKey]);
  const [result, setResult] = useState<{ key: string; diff: ReviewCommentDiff } | null>(null);

  useEffect(() => {
    if (number === undefined) return;
    let live = true;
    const read = async () => {
      const [files, commits] = await Promise.all([
        window.bridge.fetchPrDiffFiles(repo, number, undefined, undefined, route),
        window.bridge.fetchPrDiffCommits(repo, number, route),
      ]);
      if (live) setResult({ key, diff: { files, headSha: commits.at(-1)?.sha ?? null } });
    };
    void read().catch(() => { /* Keep the path and range if the cached patch is unavailable. */ });
    return () => { live = false; };
  }, [key, number, repo, route]);

  return result?.key === key ? result.diff : null;
}

export function reviewCommentDiffLines(diff: ReviewCommentDiff | null, comment: Pick<InlineReviewCommentDto, 'path' | 'commitId' | 'side' | 'startLine' | 'line' | 'replyToCommentId' | 'codeLines'>) {
  if (comment.codeLines?.length) return comment.codeLines;
  // A draft records the head. The same head can have different left-side line numbers in different comparisons.
  if (comment.replyToCommentId != null || comment.side !== 'RIGHT' || comment.commitId === null || comment.commitId !== diff?.headSha) return [];
  const file = diff.files.find(value => value.filename === comment.path);
  return file ? commentedCodeLines(file.patch, comment.side, comment.startLine, comment.line) : [];
}

export function captureReviewCodeLines(patch: string | null, comment: Pick<InlineReviewCommentDto, 'side' | 'startLine' | 'line'>): ReviewDraftCodeLine[] {
  const first = comment.startLine ?? comment.line;
  const size = comment.line - first + 1;
  if (size > REVIEW_DRAFT_CODE_MAX_LINES) return [];
  const lines = commentedCodeLines(patch, comment.side, first, comment.line);
  if (lines.length !== size || lines.some((line, index) => line.lineNumber !== first + index || line.text.includes('\0'))
    || lines.reduce((sum, line) => sum + line.text.length, 0) > REVIEW_DRAFT_CODE_MAX_CHARACTERS) return [];
  return lines.map(({ prefix, text }, index) => ({ lineNumber: first + index, prefix, text }));
}
