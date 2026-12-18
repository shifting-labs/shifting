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
import { count, flag, list, object, oneOf, optionalCount, optionalText, text } from '../pulls/wireParse';
import { parseContextBuildView, type ContextBuildViewDto } from '../repository-context/contracts';

export type MemoryKind = 'RULE' | 'RECIPE' | 'SPEC';
export type MemoryPart = 'REVIEW_COMMENT' | 'REVIEW' | 'COMMENT' | 'CLOSE';
/** Where a memory came from, with the words it rests on; the user's words and commands have no address. */
export type MemorySourceDto = ReturnType<typeof source>;
/** One rule or spec agents receive, titled with the situation it covers; `missingScope` lists scope paths gone from the monitored head. */
export type MemoryDto = ReturnType<typeof parseMemory>;
/** Whether reviews and development tasks of the workspace receive memory and the memory tool. */
export type MemorySwitchesDto = { reviews: boolean; development: boolean };
/** A guideline file every agent turn reads, at the monitored branch head. */
export type GuidelineFileDto = { path: string; bytes: number; cut: boolean; url: string };
/**
 * The latest harvest: what it read, the memories it saved, saw again, replaced or flagged for the user, how many asks it could not save
 * because memory was full, and the rules it retired to make room, each as "m12 · title".
 */
export type HarvestLastRunDto = {
  harvestId: string; label: string; startedAt: string; endedAt: string | null; pulls: number; threads: number; saved: string[]; seenAgain: number;
  replaced: number; flagged: number; refused: number; retired: string[]; outcome: 'RUNNING' | 'DONE' | 'FULL' | 'FAILED' | 'NOTHING';
};
/** The latest guides read: the guide files it read, the memories it saved, and how many it deleted because their file changed or went. */
export type GuidesLastReadDto = {
  guidesId: string; startedAt: string; endedAt: string | null; files: string[]; saved: string[]; removed: number; outcome: 'RUNNING' | 'DONE' | 'FAILED' | 'NOTHING';
};
/** The latest guides read, and the guide files at the monitored head that a read would read now. */
export type MemoryGuidesDto = { last: GuidesLastReadDto | null; unread: string[] };
/** The latest fold: how many general rules it made, and how many unused rules it retired first. */
export type LastFoldDto = {
  foldId: string; startedAt: string; endedAt: string | null; folded: number; retired: number; outcome: 'RUNNING' | 'DONE' | 'FAILED' | 'NOTHING';
};
/** A fold or retirement that can be undone: the general rule a fold made and the rules it removed, each as "m12 · title". */
export type FoldEntryDto = { id: string; kind: 'FOLDED' | 'RETIRED'; at: string; into: string | null; removed: string[] };
export type MemoryFoldsDto = { last: LastFoldDto | null; entries: FoldEntryDto[] };
/**
 * How far Learn from my PRs has read, the latest harvest, and daily learning: the last day whose closed pull requests it read, and the days it
 * skipped because more closed than one run reads.
 */
export type MemoryHarvestDto = {
  cursor: { number: number; closedAt: string } | null; last: HarvestLastRunDto | null; learnedThrough: string | null; skipped: string[];
};
/** The input tokens a day that daily learning may use across workspaces, 0 for off, and what today's runs used. */
export type DailyLearningDto = { cap: number; usedToday: number };
/**
 * What reviews are told about one group of findings, a severity or suggestion, nit or question: how many of those the user decided they used,
 * how many posted ones the author acted on out of those a later review judged, and whether the user hid it as wrong.
 */
export type OutcomeNoteDto = { key: string; kind: 'KEEP' | 'CHANGE'; group: string; used: number; decided: number; acted: number; judged: number; hidden: boolean };

/** A group of findings as a row names it: "high findings", "nits". */
export function findingGroupLabel(group: string): string {
  return ['critical', 'high', 'medium', 'low'].includes(group) ? `${group} findings` : `${group}s`;
}
/**
 * What development tasks are told about how the user's merged changes went in an area, or the repository when the area is null: for keep
 * doing, the changes that merged clean of all counted; for change, the latest that needed more of the latest five, with median sizes.
 */
export type ChangeNoteDto = {
  key: string; kind: 'KEEP' | 'CHANGE'; area: string | null; count: number; of: number; roughLines: number | null; otherLines: number | null; hidden: boolean;
};
/** An area where the user is growing, where reviews and tasks explain their choices and leave design decisions to the user. */
export type GrowthNoteDto = { key: string; area: string; how: string; hidden: boolean };
export type MemoryOutcomesDto = { reviews: OutcomeNoteDto[]; development: ChangeNoteDto[]; growing: GrowthNoteDto[] };
export type MemoryPageDto = {
  memories: MemoryDto[]; switches: MemorySwitchesDto; guidelines: GuidelineFileDto[]; head: string | null; harvest: MemoryHarvestDto; guides: MemoryGuidesDto;
  folds: MemoryFoldsDto; outcomes: MemoryOutcomesDto;
};
/** Learn from my PRs, or Learn from this PR with the pull request and its repository. */
export type StartMemoryHarvestRequest = { requestKey: string; expectedBuildSequence: number; pull: number | null; repo: string | null };
/** Whether a run started, and how many pull requests and new maintainer threads it found. */
export type MemoryHarvestStartedDto = { started: boolean; pulls: number; threads: number; view: ContextBuildViewDto };
/** Read guides or Fold now: a run that takes only its request key and the build sequence it expects. */
export type StartMemoryRunRequest = { requestKey: string; expectedBuildSequence: number };
/** Whether a run started, how many guide files it reads, and how many memories of guide files gone from the head were deleted. */
export type MemoryGuidesReadDto = { started: boolean; files: number; removed: number; view: ContextBuildViewDto };
/** Whether a fold run started, and how many rules reviews never used were retired first. */
export type MemoryFoldStartedDto = { started: boolean; retired: number; view: ContextBuildViewDto };
/** A closed pull request of the monitored repository that a typed number or title words named, to learn from. */
export type MemoryPullDto = { number: number; title: string; closedAt: string; merged: boolean };

const strings = (value: unknown, what: string): string[] => list(value, what, item => text(item, what));

function source(value: unknown) {
  const item = object(value, 'memory source');
  const part = item.pullRequest == null ? null : object(item.pullRequest, 'memory source pull request');
  const user = item.user == null ? null : object(item.user, 'memory source user');
  const command = item.command == null ? null : object(item.command, 'memory source command');
  return {
    kind: oneOf(item.kind, ['PULL_REQUEST', 'PAGE', 'USER', 'COMMAND'], 'memory source kind'), url: optionalText(item.url),
    quote: text(item.quote, 'memory source quote'), at: text(item.at, 'memory source time'), section: optionalText(item.section),
    user: user === null ? null : { where: oneOf(user.where, ['TASK_MESSAGE', 'REVIEW_MESSAGE', 'RESOLVE', 'DISMISS', 'LESSON'], 'memory source where'),
      id: text(user.id, 'memory source user id'), item: text(user.item, 'memory source user item') },
    command: command === null ? null : { taskId: text(command.taskId, 'memory source command task'), turnId: text(command.turnId, 'memory source command turn'),
      command: text(command.command, 'memory source command'), directory: text(command.directory, 'memory source command directory'),
      commit: text(command.commit, 'memory source command commit') },
    pullRequest: part === null ? null : {
      number: count(part.number, 'memory source pull request number'), part: oneOf(part.part, ['REVIEW_COMMENT', 'REVIEW', 'COMMENT', 'CLOSE'], 'memory source part'),
      author: text(part.author, 'memory source author'), maintainer: flag(part.maintainer, 'memory source maintainer'), merged: flag(part.merged, 'memory source merged'),
      resolved: flag(part.resolved, 'memory source resolved'), outdated: flag(part.outdated, 'memory source outdated'),
    },
  };
}

export function parseMemory(value: unknown) {
  const entry = object(value, 'memory');
  const item = object(entry.memory, 'memory');
  const origin = object(item.origin, 'memory origin');
  const previous = item.previous == null ? null : object(item.previous, 'memory previous version');
  return {
    id: text(item.id, 'memory id'), kind: oneOf(item.kind, ['RULE', 'RECIPE', 'SPEC'], 'memory kind'), title: text(item.title, 'memory title'),
    text: text(item.text, 'memory text'),
    scope: strings(item.scope, 'memory scope'), sources: list(item.sources, 'memory sources', source),
    origin: { user: flag(origin.user, 'memory origin'), description: text(origin.description, 'memory origin'), taskId: optionalText(origin.taskId) },
    version: count(item.version, 'memory version'),
    previous: previous === null ? null : { title: text(previous.title, 'memory previous title'), text: text(previous.text, 'memory previous text'),
      scope: strings(previous.scope, 'memory previous scope') },
    delivered: count(item.delivered, 'memory deliveries'), cited: count(item.cited, 'memory citations'),
    reports: list(item.reports, 'memory reports', report => {
      const found = object(report, 'memory report');
      return { reason: text(found.reason, 'memory report reason'), quote: text(found.quote, 'memory report quote'), taskId: text(found.taskId, 'memory report task'),
        at: text(found.at, 'memory report time') };
    }),
    missingScope: strings(entry.missingScope, 'memory missing scope'), createdAt: text(item.createdAt, 'memory time'), updatedAt: text(item.updatedAt, 'memory time'),
  };
}

export function parseMemorySwitches(value: unknown): MemorySwitchesDto {
  const item = object(value, 'memory switches');
  return { reviews: flag(item.reviews, 'memory switch for reviews'), development: flag(item.development, 'memory switch for development') };
}

export function parseMemoryPage(value: unknown): MemoryPageDto {
  const item = object(value, 'memory page');
  return {
    memories: list(item.memories, 'memories', parseMemory), switches: parseMemorySwitches(item.switches),
    guidelines: list(item.guidelines, 'guideline files', file => {
      const found = object(file, 'guideline file');
      return { path: text(found.path, 'guideline path'), bytes: count(found.bytes, 'guideline size'), cut: flag(found.cut, 'guideline cut'),
        url: text(found.url, 'guideline address') };
    }),
    head: optionalText(item.head),
    harvest: harvest(item.harvest),
    guides: guides(item.guides),
    folds: folds(item.folds),
    outcomes: outcomes(item.outcomes),
  };
}

function outcomes(value: unknown): MemoryOutcomesDto {
  const item = object(value, 'outcome notes');
  return { reviews: list(item.reviews, 'review outcome notes', parseOutcomeNote), development: list(item.development, 'development outcome notes', parseChangeNote),
    growing: list(item.growing, 'growth notes', note => {
      const found = object(note, 'growth note');
      return { key: text(found.key, 'growth note key'), area: text(found.area, 'growth note area'), how: text(found.how, 'growth note level'),
        hidden: flag(found.hidden, 'growth note hidden') };
    }) };
}

export function parseChangeNote(value: unknown): ChangeNoteDto {
  const item = object(value, 'change note');
  return { key: text(item.key, 'change note key'), kind: oneOf(item.kind, ['KEEP', 'CHANGE'], 'change note kind'), area: optionalText(item.area, 'change note area'),
    count: count(item.count, 'change note count'), of: count(item.of, 'change note total'), roughLines: optionalCount(item.roughLines, 'change note size'),
    otherLines: optionalCount(item.otherLines, 'change note size'), hidden: flag(item.hidden, 'change note hidden') };
}

export function parseOutcomeNote(value: unknown): OutcomeNoteDto {
  const item = object(value, 'outcome note');
  return { key: text(item.key, 'outcome note key'), kind: oneOf(item.kind, ['KEEP', 'CHANGE'], 'outcome note kind'), group: text(item.group, 'outcome note group'),
    used: count(item.used, 'outcome note used'), decided: count(item.decided, 'outcome note decided'), acted: count(item.acted, 'outcome note acted'),
    judged: count(item.judged, 'outcome note judged'), hidden: flag(item.hidden, 'outcome note hidden') };
}

/** That's wrong, or Show again, on an outcome note. */
export function parseOutcomeHide(key: unknown, hidden: unknown): { key: string; hidden: boolean } {
  return { key: text(key, 'outcome note key'), hidden: flag(hidden, 'outcome note hidden') };
}

function harvest(value: unknown): MemoryHarvestDto {
  const item = object(value, 'harvest');
  const cursor = item.cursor == null ? null : object(item.cursor, 'harvest cursor');
  const last = item.last == null ? null : object(item.last, 'last harvest');
  return {
    cursor: cursor === null ? null : { number: count(cursor.number, 'harvest cursor'), closedAt: text(cursor.closedAt, 'harvest cursor time') },
    last: last === null ? null : {
      harvestId: text(last.harvestId, 'harvest id'), label: text(last.label, 'harvest label'), startedAt: text(last.startedAt, 'harvest start'),
      endedAt: optionalText(last.endedAt), pulls: count(last.pulls, 'harvest pulls'), threads: count(last.threads, 'harvest threads'),
      saved: strings(last.saved, 'harvest saves'), seenAgain: count(last.seenAgain, 'harvest repeats'), replaced: count(last.replaced, 'harvest replacements'),
      flagged: count(last.flagged, 'harvest flags'), refused: count(last.refused, 'harvest refusals'), retired: strings(last.retired, 'harvest retirements'),
      outcome: oneOf(last.outcome, ['RUNNING', 'DONE', 'FULL', 'FAILED', 'NOTHING'], 'harvest outcome'),
    },
    learnedThrough: optionalText(item.learnedThrough), skipped: strings(item.skipped, 'skipped days'),
  };
}

export function parseDailyLearning(value: unknown): DailyLearningDto {
  const item = object(value, 'daily learning');
  return { cap: count(item.cap, 'daily cap'), usedToday: count(item.usedToday, 'tokens used today') };
}

export function parseDailyCap(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0 || value > 1_000_000_000) throw new Error('Malformed daily cap');
  return value;
}

function guides(value: unknown): MemoryGuidesDto {
  const item = object(value, 'guides');
  const last = item.last == null ? null : object(item.last, 'last guides read');
  return {
    last: last === null ? null : {
      guidesId: text(last.guidesId, 'guides read id'), startedAt: text(last.startedAt, 'guides read start'), endedAt: optionalText(last.endedAt),
      files: strings(last.files, 'guides read files'), saved: strings(last.saved, 'guides read saves'), removed: count(last.removed, 'guides read removals'),
      outcome: oneOf(last.outcome, ['RUNNING', 'DONE', 'FAILED', 'NOTHING'], 'guides read outcome'),
    },
    unread: strings(item.unread, 'unread guides'),
  };
}

function folds(value: unknown): MemoryFoldsDto {
  const item = object(value, 'folds');
  const last = item.last == null ? null : object(item.last, 'last fold');
  return {
    last: last === null ? null : {
      foldId: text(last.foldId, 'fold id'), startedAt: text(last.startedAt, 'fold start'), endedAt: optionalText(last.endedAt),
      folded: count(last.folded, 'fold count'), retired: count(last.retired, 'fold retirements'),
      outcome: oneOf(last.outcome, ['RUNNING', 'DONE', 'FAILED', 'NOTHING'], 'fold outcome'),
    },
    entries: list(item.entries, 'folds', entry => {
      const found = object(entry, 'fold');
      return { id: text(found.id, 'fold id'), kind: oneOf(found.kind, ['FOLDED', 'RETIRED'], 'fold kind'), at: text(found.at, 'fold time'),
        into: optionalText(found.into), removed: strings(found.removed, 'folded rules') };
    }),
  };
}

export function parseMemoryFoldStarted(value: unknown, workspaceId: string): MemoryFoldStartedDto {
  const item = object(value, 'fold start');
  return { started: flag(item.started, 'fold start'), retired: count(item.retired, 'fold retirements'), view: parseContextBuildView(item.view, workspaceId) };
}

export function parseFoldId(value: unknown): string {
  if (typeof value !== 'string' || !/^fold-[0-9a-f-]{36}$/.test(value)) throw new Error('Malformed fold id');
  return value;
}

export function parseMemoryGuidesRead(value: unknown, workspaceId: string): MemoryGuidesReadDto {
  const item = object(value, 'guides read');
  return { started: flag(item.started, 'guides read start'), files: count(item.files, 'guides read files'), removed: count(item.removed, 'guides read removals'),
    view: parseContextBuildView(item.view, workspaceId) };
}

export function parseStartMemoryRunRequest(value: unknown): StartMemoryRunRequest {
  const item = object(value, 'run request');
  for (const key of Object.keys(item)) if (!['requestKey', 'expectedBuildSequence'].includes(key)) throw new Error(`Malformed run request: ${key}`);
  const requestKey = text(item.requestKey, 'run request key');
  const sequence = count(item.expectedBuildSequence, 'run request sequence');
  if (requestKey.trim() === '' || !Number.isSafeInteger(sequence) || sequence < 0) throw new Error('Malformed run request');
  return { requestKey, expectedBuildSequence: sequence };
}

export function parseMemoryHarvestStarted(value: unknown, workspaceId: string): MemoryHarvestStartedDto {
  const item = object(value, 'harvest start');
  return { started: flag(item.started, 'harvest start'), pulls: count(item.pulls, 'harvest pulls'), threads: count(item.threads, 'harvest threads'),
    view: parseContextBuildView(item.view, workspaceId) };
}

export function parseMemoryPulls(value: unknown): MemoryPullDto[] {
  return list(value, 'pull requests', item => {
    const found = object(item, 'pull request');
    return { number: count(found.number, 'pull request number'), title: text(found.title, 'pull request title'),
      closedAt: text(found.closedAt, 'pull request close time'), merged: flag(found.merged, 'pull request merge') };
  });
}

export function parseMemoryPullQuery(value: unknown): string {
  if (typeof value !== 'string' || value.length > 200) throw new Error('Malformed pull request search');
  return value;
}

export function parseStartMemoryHarvestRequest(value: unknown): StartMemoryHarvestRequest {
  const item = object(value, 'harvest request');
  for (const key of Object.keys(item)) if (!['requestKey', 'expectedBuildSequence', 'pull', 'repo'].includes(key)) throw new Error(`Malformed harvest request: ${key}`);
  const requestKey = text(item.requestKey, 'harvest request key');
  const sequence = count(item.expectedBuildSequence, 'harvest request sequence');
  const pull = item.pull == null ? null : count(item.pull, 'harvest pull request');
  const repo = item.repo == null ? null : text(item.repo, 'harvest repository');
  if (requestKey.trim() === '' || !Number.isSafeInteger(sequence) || sequence < 0 || (pull !== null && (!Number.isSafeInteger(pull) || pull < 1))
    || (pull === null) !== (repo === null) || (repo !== null && !/^[A-Za-z0-9-]+\/(?!\.\.?$)[\w.-]+$/.test(repo))) {
    throw new Error('Malformed harvest request');
  }
  return { requestKey, expectedBuildSequence: sequence, pull, repo };
}

/** Request values the main process checks before calling the backend. */
export function parseMemoryId(value: unknown): string {
  if (typeof value !== 'string' || !/^m[1-9][0-9]{0,17}$/.test(value)) throw new Error('Malformed memory id');
  return value;
}
export function parseMemoryVersion(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1) throw new Error('Malformed memory version');
  return value;
}
export function parseMemoryTitle(value: unknown): string {
  if (typeof value !== 'string' || value.trim() === '' || value.length > 200) throw new Error('Malformed memory title');
  return value;
}
export function parseMemoryText(value: unknown): string {
  if (typeof value !== 'string' || value.trim() === '' || value.length > 2000) throw new Error('Malformed memory text');
  return value;
}
