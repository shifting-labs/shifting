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
import type { parseTeamActivity, parseTeamDirectory } from './contracts';

/** A user on the circle's server, keyed by the provider's numeric user ID. */
export type TeamMember = TeamCircle['members'][number];
/** Keep in step with TeamCircle.Avatar in the backend. */
export const CIRCLE_COLORS = ['blue', 'green', 'purple', 'orange', 'red', 'pink', 'teal', 'gray'] as const;
export const CIRCLE_SHAPES = ['square', 'circle'] as const;
/** A circle's avatar: a solid palette color, drawn as a rounded square or a circle. */
export type CircleAvatar = { color: typeof CIRCLE_COLORS[number]; shape: typeof CIRCLE_SHAPES[number] };
export type TeamCircle = TeamDirectory['circles'][number];
/** One hosting account's private circles; their people are users on that account's server. */
export type TeamDirectory = ReturnType<typeof parseTeamDirectory>;
export type TeamCircleInput = { name: string; description: string; avatar: CircleAvatar; repositories: string[] };
export type TeamMemberInput = Pick<TeamMember, 'remoteId' | 'login'>;
export type TeamCreateInput = TeamCircleInput & { members: TeamMemberInput[] };
/** Activity's type chips, then the drill-down metrics every count links to. */
export const TEAM_ACTIVITY_FILTERS = ['all', 'merged', 'reviews', 'issues', 'prs-opened', 'authored-merges', 'merges-performed', 'reviews-performed',
  'issues-opened', 'issues-closed', 'comments', 'interactions', 'shared'] as const;
export type TeamActivityFilter = typeof TEAM_ACTIVITY_FILTERS[number];
export type TeamActivityQuery = { circleId?: string; memberId?: number; days?: number; limit?: number; filter?: TeamActivityFilter };
export const TEAM_EVENT_KINDS = ['PR_OPENED', 'PR_MERGED', 'PR_REVIEWED', 'PR_COMMENT', 'PR_REVIEW_COMMENT', 'REVIEW_REQUESTED', 'ISSUE_OPENED', 'ISSUE_CLOSED', 'ISSUE_COMMENT'] as const;
export type TeamEventKind = typeof TEAM_EVENT_KINDS[number];

export type TeamActivitySnapshot = ReturnType<typeof parseTeamActivity>;
export type TeamActivityEvent = TeamActivitySnapshot['events'][number];
export type TeamStatistics = TeamActivitySnapshot['totals'];
export type TeamPersonStatistics = TeamActivitySnapshot['people'][number];
/** Matching updates on one local day. Outside the collected window a zero means unknown. */
export type TeamDay = TeamActivitySnapshot['days'][number];
export type TeamCoverage = TeamActivitySnapshot['coverage'];
