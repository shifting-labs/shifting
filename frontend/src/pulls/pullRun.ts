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
import { createContext, type ReactNode, type RefObject } from 'react';
import type { PullRequestDetailDto, PullRequestDto, PullRequestViewer } from '../types';
import type { ReviewNavigationTarget } from './agent-review/AgentReviewTab';
import type { AgentReviewDto } from './agent-review/contracts';
import type { PullDetailUpdater } from './pullDetail';

/** What the page of a pull request gives the run to draw its part from. */
export type RunPage = {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  /** The user's own reviewer's review of it, once loaded; null when there is none. */
  review: AgentReviewDto | null;
  viewer: PullRequestViewer | null;
  onReviewChange: (review: AgentReviewDto) => void;
  onDetailUpdate: PullDetailUpdater;
  /** Opens Changes at a comment's lines. */
  onNavigate: (target: ReviewNavigationTarget) => void;
  /** Opens Changes on these commits alone, the first to the last. */
  onShowCommits: (first: string, last: string) => void;
};

/** A run over several pull requests, for the page of the one it is on. */
export type PullRun = {
  /** Where the run is and the way to the next, before the page's own actions. */
  tools: ReactNode;
  /** What submitting a review goes on to, as its button says after the verdict, such as "go to next"; without it the page stays. */
  then?: string;
  onSubmitted: (event: 'COMMENT' | 'APPROVE' | 'REQUEST_CHANGES') => void;
  /** Over the description: who asked, and what there is to check. */
  lead: (page: RunPage) => ReactNode;
  /** Set by the page: leaves it, once unsaved work may be dropped. */
  leave: RefObject<((act: () => void) => void) | null>;
};

export const PullRunContext = createContext<PullRun | null>(null);
