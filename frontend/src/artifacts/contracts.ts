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
import type { AgentHistoryPageDto, AgentPendingApprovalDto } from '../types';
import { parseAgentPendingApprovals } from '../agents/events';
import { count, flag, list, object, oneOf, optionalText, text } from '../pulls/wireParse';

/** A conversation; its title becomes its first page's title once there is one. `story` marks a story Shifting drafted from finished work. */
export type ArtifactDto = { id: string; title: string; working: boolean; updatedAt: string; story: ArtifactStoryDto | null };

/** The finished work a story page tells: its items, the first leading, and whether the user kept the draft. */
export type ArtifactStoryDto = {
  key: string;
  kind: 'CHANGE' | 'EPIC' | 'PICKED';
  items: { subject: string; title: string }[];
  state: 'DRAFT' | 'KEPT' | 'DISCARDED';
};

/** A conversation in the list, with how many pages it made (versions not counted). */
export type ArtifactRowDto = { artifact: ArtifactDto; pages: number };

/** A page the agent offered in a turn, and the user's answer; it shows at the end of that turn. */
export type ArtifactOfferDto = { id: string; turnId: string; title: string; covers: string; state: 'SHOWN' | 'ACCEPTED' | 'DISMISSED' };

/** One saved version of a page; `key` names the page across its versions, and `turnId` the turn that saved it, when known. */
export type ArtifactPageDto = { id: string; key: string; version: number; title: string; commit: string; writtenAt: string; turnId: string | null };

/** A conversation apart from its agent events, which are read on their own; `questions` are the approval ids still open. */
export type ArtifactViewDto = { artifact: ArtifactDto; offers: ArtifactOfferDto[]; pages: ArtifactPageDto[]; questions: string[]; pendingApprovals: AgentPendingApprovalDto[] };

/** One version of a brief: its saved page, and what that page concluded against the user's rules; null when it was written with none. */
export type BriefPageDto = ArtifactPageDto & { verdict: 'GOOD' | 'NOT_GOOD' | null };

/** What a brief is of: an agent task's work, a pull request, or both once the task has opened one. */
export type BriefSubject = { taskId?: string; pull?: { repo: string; number: number } };

/**
 * A brief: every version written, oldest first. `artifactId` is null until the first page is written, `writingSince`
 * is when the page being written now was asked for, and `failure` says why the last write left none.
 */
export type BriefDto = { artifactId: string | null; writingSince: string | null; failure: string | null; pages: BriefPageDto[] };

/** The user's rules for what makes work not good, one a line: for every repository, and for this one alone. */
/** A rule Shifting ships for every repository: its words are fixed, and it can only be switched off. */
export type BuiltInRuleDto = { id: string; text: string; on: boolean };
export type BriefRulesDto = { everywhere: string; repository: string; builtIn: BuiltInRuleDto[] };

/** Which page version to show. */
export type ArtifactTarget = { workspaceId: string; artifactId: string; pageId: string };
export type ArtifactReaderPage = Pick<ArtifactPageDto, 'id' | 'key' | 'version' | 'title' | 'commit'>;
/** `bare` leaves the reader's own bar and version pickers out, for a host that draws them itself. */
export type ArtifactReaderTarget = ArtifactTarget & { pages: ArtifactReaderPage[]; bare?: boolean };

/** What a bare reader tells its host: the section being read, and whether its index is open. */
export type ArtifactReaderState = { section: string; index: boolean };

export type ArtifactBounds = { x: number; y: number; width: number; height: number };

export type ArtifactBridge = {
  /** Newest first. */
  listArtifacts: (workspaceId: string) => Promise<ArtifactRowDto[]>;
  startArtifact: (workspaceId: string, text: string) => Promise<ArtifactViewDto>;
  viewArtifact: (workspaceId: string, artifactId: string) => Promise<ArtifactViewDto>;
  sendArtifact: (workspaceId: string, artifactId: string, text: string) => Promise<ArtifactViewDto>;
  /** A bounded conversation window, latest first unless an adjacent cursor is supplied. */
  artifactEvents: (workspaceId: string, artifactId: string, before?: string, after?: string) => Promise<AgentHistoryPageDto>;
  answerArtifactOffer: (workspaceId: string, artifactId: string, offerId: string, accept: boolean) => Promise<ArtifactViewDto>;
  /** Answers a question the agent asked with choices; `answers` is keyed by each question's text. */
  answerArtifactQuestion: (workspaceId: string, artifactId: string, approvalId: string, allow: boolean, answers: Record<string, string>) => Promise<ArtifactViewDto>;
  stopArtifact: (workspaceId: string, artifactId: string) => Promise<void>;
  /** Keeps a drafted story, or discards it, which takes it off the list. */
  decideArtifactStory: (workspaceId: string, artifactId: string, keep: boolean) => Promise<ArtifactViewDto>;
  /** Null bounds cover a live page; a null target releases it. A new DOM focus choice cancels restoration. */
  showArtifact: (target: ArtifactReaderTarget | null, bounds: ArtifactBounds | null, allowFocusRestore?: boolean) => Promise<void>;
  onArtifactReading: (listener: (target: ArtifactTarget) => void) => () => void;
  /** Opens or closes the index inside the page shown. */
  toggleArtifactIndex: () => Promise<void>;
  onArtifactReader: (listener: (state: ArtifactReaderState) => void) => () => void;
  /** A subject that names both finds the pull request's brief, else the one its task wrote before the pull request existed. */
  getBrief: (workspaceId: string, subject: BriefSubject) => Promise<BriefDto>;
  /** Starts writing the brief and answers at once; read again for the page. */
  writeBrief: (workspaceId: string, subject: BriefSubject) => Promise<BriefDto>;
  getBriefRules: (workspaceId: string) => Promise<BriefRulesDto>;
  saveBriefRules: (workspaceId: string, rules: BriefRulesDto) => Promise<BriefRulesDto>;
};

function parseArtifact(value: unknown): ArtifactDto {
  const item = object(value, 'artifact');
  return { id: text(item.id, 'artifact id'), title: text(item.title, 'artifact title'), working: flag(item.working, 'artifact working'),
    updatedAt: text(item.updatedAt, 'artifact time'), story: item.story === undefined || item.story === null ? null : parseStory(item.story) };
}

function parseStory(value: unknown): ArtifactStoryDto {
  const story = object(value, 'story');
  return {
    key: text(story.key, 'story key'),
    kind: oneOf(story.kind, ['CHANGE', 'EPIC', 'PICKED'] as const, 'story kind'),
    items: list(story.items, 'story items').map(entry => {
      const item = object(entry, 'story item');
      return { subject: text(item.subject, 'story item subject'), title: text(item.title, 'story item title') };
    }),
    state: oneOf(story.state, ['DRAFT', 'KEPT', 'DISCARDED'] as const, 'story state'),
  };
}

export function parseArtifactRows(value: unknown): ArtifactRowDto[] {
  return list(value, 'artifacts').map(entry => {
    const row = object(entry, 'artifact row');
    return { artifact: parseArtifact(row.artifact), pages: count(row.pages, 'artifact pages') };
  });
}

export function parseArtifactView(value: unknown): ArtifactViewDto {
  const view = object(value, 'artifact view');
  const artifact = parseArtifact(view.artifact);
  return {
    artifact,
    offers: list(view.offers, 'artifact offers').map(entry => {
      const offer = object(entry, 'artifact offer');
      return { id: text(offer.id, 'offer id'), turnId: text(offer.turnId, 'offer turn'), title: text(offer.title, 'offer title'), covers: text(offer.covers, 'offer covers'),
        state: oneOf(offer.state, ['SHOWN', 'ACCEPTED', 'DISMISSED'] as const, 'offer state') };
    }),
    pages: list(view.pages, 'artifact pages').map(parseSavedPage),
    questions: list(view.questions, 'artifact questions').map(entry => text(entry, 'question id')),
    pendingApprovals: list(view.pendingApprovals, 'artifact pending approvals').map(entry => {
      const approval = object(entry, 'artifact approval');
      return parseAgentPendingApprovals([approval], artifact.id, text(approval.turnId, 'approval turn'))[0];
    }),
  };
}

function parseSavedPage(entry: unknown): ArtifactPageDto {
  const page = object(entry, 'artifact page');
  return { id: text(page.id, 'page id'), key: text(page.key, 'page key'), version: count(page.version, 'page version'), title: text(page.title, 'page title'),
    commit: text(page.commit, 'page commit'), writtenAt: text(page.writtenAt, 'page time'), turnId: optionalText(page.turnId, 'page turn') };
}

export function parseBrief(value: unknown): BriefDto {
  const brief = object(value, 'brief');
  return { artifactId: optionalText(brief.artifactId, 'brief artifact'), writingSince: optionalText(brief.writingSince, 'brief writing time'),
    failure: optionalText(brief.failure, 'brief failure'), pages: list(brief.versions, 'brief versions').map(entry => {
      const version = object(entry, 'brief version');
      return { ...parseSavedPage(version.page), verdict: version.verdict == null ? null : oneOf(version.verdict, ['GOOD', 'NOT_GOOD'] as const, 'brief verdict') };
    }) };
}

export function parseBriefRules(value: unknown): BriefRulesDto {
  const rules = object(value, 'brief rules');
  return {
    everywhere: text(rules.everywhere, 'rules for every repository'),
    repository: text(rules.repository, 'rules for this repository'),
    builtIn: list(rules.builtIn, 'built-in rules').map((entry, index) => {
      const rule = object(entry, `built-in rule ${index}`);
      return { id: text(rule.id, 'built-in rule id'), text: text(rule.text, 'built-in rule'), on: flag(rule.on, 'built-in rule switch') };
    }),
  };
}

export function parseArtifactPage(value: unknown): string {
  return text(object(value, 'artifact page').html, 'artifact page');
}

export function parseArtifactTarget(value: unknown): ArtifactReaderTarget {
  const target = object(value, 'artifact target');
  const pages = list(target.pages, 'artifact pages').map(entry => {
    const page = object(entry, 'artifact page');
    return { id: text(page.id, 'page id'), key: text(page.key, 'page key'), version: count(page.version, 'page version'),
      title: text(page.title, 'page title'), commit: text(page.commit, 'page commit') };
  });
  const pageId = text(target.pageId, 'artifact page');
  if (!pages.some(page => page.id === pageId) || new Set(pages.map(page => page.id)).size !== pages.length) throw new Error('Invalid artifact pages');
  return { workspaceId: text(target.workspaceId, 'workspace'), artifactId: text(target.artifactId, 'artifact'), pageId, pages, bare: target.bare === true };
}
