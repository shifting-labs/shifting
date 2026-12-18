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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { ContextBuildViewDto } from '../repository-context/contracts';
import type { SpecCheckData } from '../repository-context/ContextSpecCheck';
import type { FoldEntryDto, GuidesLastReadDto, HarvestLastRunDto, LastFoldDto, MemoryDto, MemoryPageDto } from './contracts';
import { FoldCard, GuidesCard, LearnCard } from './MemoryPage';

const memory: MemoryDto = {
  id: 'm31', kind: 'RULE', title: 'Connector session properties', text: 'When a connector adds a session property, give it a catalog property too.',
  scope: ['plugin/'],
  sources: [{ kind: 'PULL_REQUEST', url: 'https://github.com/owner/repository/pull/31188', quote: 'Please add a catalog property too.', at: '2026-10-01T00:00:00Z',
    section: null, pullRequest: { number: 31188, part: 'REVIEW_COMMENT', author: 'alice', maintainer: true, merged: true, resolved: true, outdated: false },
    user: null, command: null }],
  origin: { user: false, description: 'Learn from my PRs', taskId: 'task' }, version: 1, previous: null, delivered: 0, cited: 0, reports: [], missingScope: [],
  createdAt: '2026-10-02T00:00:00Z', updatedAt: '2026-10-02T00:00:00Z',
};
const idle: ContextBuildViewDto = { buildRequestSequence: 3, canStart: true, build: null };
const page = (last: HarvestLastRunDto | null, cursor: number | null = null): MemoryPageDto => ({ memories: [memory], switches: { reviews: true, development: true },
  guidelines: [], head: null, harvest: { cursor: cursor === null ? null : { number: cursor, closedAt: '2026-10-01T00:00:00Z' }, last, learnedThrough: null, skipped: [] },
  guides: { last: null, unread: [] }, folds: { last: null, entries: [] }, outcomes: { reviews: [], development: [], growing: [] } });
const data = (build: ContextBuildViewDto): SpecCheckData => ({ workspaceId: 'w', repository: 'owner/repository', checks: [], build, now: 0,
  model: { label: 'Codex · Sol', blocker: null } });
const last = (outcome: HarvestLastRunDto['outcome']): HarvestLastRunDto => ({ harvestId: 'h', label: 'Learn from my PRs', startedAt: '2026-10-02T00:00:00Z',
  endedAt: null, pulls: 12, threads: 31, saved: ['m31'], seenAgain: 2, replaced: 1, flagged: 1, refused: 0, retired: [], outcome });
const render = (value: MemoryPageDto, build: ContextBuildViewDto) => renderToStaticMarkup(<LearnCard page={value} data={data(build)} busy={false}
  onLearn={() => {}} onSearch={async () => []} onStop={() => {}} onDelete={() => {}} onOpen={() => {}} />);

describe('LearnCard', () => {
  it('offers Learn from my PRs and says how far earlier harvests read', () => {
    expect(render(page(null), idle)).toContain('Reads the newest closed pull requests you wrote or reviewed, up to 30');
    const markup = render(page(null, 31201), idle);
    expect(markup).toContain('Learned through #31201');
    expect(markup).toContain('Learn from my PRs</button>');
    expect(markup).toContain('Starts 1 run · reads the maintainer threads it finds and saves rules · Codex · Sol');
    expect(markup).toContain('Learn from one closed pull request<input type="search"');
    expect(markup).toContain('placeholder="Number, link or title words"');
    expect(markup).toContain('learns on its own from every pull request closed the day before');
    const daily = render({ ...page(null), harvest: { ...page(null).harvest, learnedThrough: '2026-10-01', skipped: ['2026-09-28'] } }, idle);
    expect(daily).toContain('learned through 2026-10-01.');
    expect(daily).toContain('Skipped 2026-09-28: more than 30 closed');
  });

  it('lists what the last harvest saved, with Delete, and its counts', () => {
    const markup = render(page(last('DONE'), 31240), idle);
    expect(markup).toContain('Learn from my PRs read 31 maintainer threads in 12 pull requests');
    expect(markup).toContain(' · 1 new');
    expect(markup).toContain(' · 2 seen again');
    expect(markup).toContain(' · 1 replaced');
    expect(markup).toContain(' · 1 flagged for you');
    expect(markup).toContain('>Connector session properties</button>');
    expect(markup).toContain('>Delete</button>');
    expect(render(page(last('NOTHING')), idle)).toContain('found no new maintainer threads in 12 pull requests');
    expect(markup).not.toContain('Memory is full');
    expect(markup).not.toContain('Retired to make room');
    expect(render(page(last('FAILED')), idle)).toContain('did not finish; what it saved is kept');
  });

  it('says when memory was full and what it retired to make room', () => {
    const markup = render(page({ ...last('FULL'), refused: 2, retired: ['m4 · Old ask', 'm9 · Older ask'] }), idle);
    expect(markup).toContain('Memory is full: 2 asks not saved, and no rule is left that Learn may');
    expect(markup).toContain('the next run reads those threads again');
    expect(markup).toContain('Retired to make room: m4 · Old ask; m9 · Older ask');
    expect(markup).toContain('>Connector session properties</button>');
  });

  it('follows a running harvest with its activity and Stop', () => {
    const running: ContextBuildViewDto = { buildRequestSequence: 4, canStart: false, build: { kind: 'HARVEST', requestKey: 'k', taskId: 'task', checkId: 'h',
      task: null, activeTurn: { cancellationRequestedAt: null }, pendingApprovals: 0, outcome: 'RUNNING', detail: null,
      activity: [{ at: '2026-10-02T00:00:00Z', text: 'Saved m31 · When a connector adds a session property', tone: 'DONE' }] } };
    const markup = render(page(last('RUNNING')), running);
    expect(markup).toContain('reading 31 maintainer threads in 12 pull requests');
    expect(markup).toContain('Saved m31');
    expect(markup).toContain('>Stop</button>');
    expect(markup).not.toContain('Learn from my PRs</button>');
    expect(markup).not.toContain('Learn from one closed pull request');
  });
});

describe('GuidesCard', () => {
  const read = (outcome: GuidesLastReadDto['outcome']): GuidesLastReadDto => ({ guidesId: 'g', startedAt: '2026-10-02T00:00:00Z', endedAt: null,
    files: ['AGENTS.md', 'CONTRIBUTING.md'], saved: ['m31'], removed: 2, outcome });
  const guides = (last: GuidesLastReadDto | null, unread: string[], build: ContextBuildViewDto = idle) => renderToStaticMarkup(<GuidesCard
    page={{ ...page(null), guides: { last, unread } }} data={data(build)} busy={false} onRead={() => {}} onStop={() => {}} onDelete={() => {}} onOpen={() => {}} />);

  it('lists the guide files a read would read and offers Read guides', () => {
    const markup = guides(null, ['AGENTS.md', 'CONTRIBUTING.md', 'doc/developers/contributing.rst', 'pyproject.toml']);
    expect(markup).toContain('4 guide files new or changed since the last read: AGENTS.md, CONTRIBUTING.md, doc/developers/contributing.rst, +1 more');
    expect(markup).toContain('Read guides</button>');
    expect(markup).toContain('Starts 1 run · saves conventions as specs and commands as recipes · Codex · Sol');
    expect(guides(null, [])).toContain('No contributor guide, agent instructions or lint and test configuration found');
  });

  it('shows what the last read saved and deleted, or that it did not finish', () => {
    const markup = guides(read('DONE'), []);
    expect(markup).toContain('Every guide file at the monitored head has been read.');
    expect(markup).toContain('Read 2 guide files');
    expect(markup).toContain(' · 1 saved');
    expect(markup).toContain(' · 2 earlier ones deleted');
    expect(markup).toContain('>Connector session properties</button>');
    expect(guides(read('FAILED'), ['AGENTS.md'])).toContain('The last read did not finish');
  });

  it('follows a running read with its activity and Stop', () => {
    const running: ContextBuildViewDto = { buildRequestSequence: 4, canStart: false, build: { kind: 'GUIDES', requestKey: 'k', taskId: 'task', checkId: 'g',
      task: null, activeTurn: { cancellationRequestedAt: null }, pendingApprovals: 0, outcome: 'RUNNING', detail: null,
      activity: [{ at: '2026-10-02T00:00:00Z', text: 'Saved 12 memories from the guides', tone: 'DONE' }] } };
    const markup = guides(read('RUNNING'), [], running);
    expect(markup).toContain('Reading 2 guide files');
    expect(markup).toContain('Saved 12 memories from the guides');
    expect(markup).toContain('>Stop</button>');
    expect(markup).not.toContain('Read guides</button>');
  });
});

describe('FoldCard', () => {
  const folded: FoldEntryDto = { id: 'fold-1', kind: 'FOLDED', at: '2026-10-02T00:00:00Z', into: 'm40 · Extend existing tests',
    removed: ['m12 · Extend the common checks', 'm13 · Add a case to the existing test'] };
  const retired: FoldEntryDto = { id: 'fold-2', kind: 'RETIRED', at: '2026-10-02T00:00:00Z', into: null, removed: ['m9 · Old ask'] };
  const fold = (last: LastFoldDto | null, entries: FoldEntryDto[], build: ContextBuildViewDto = idle) => renderToStaticMarkup(<FoldCard
    page={{ ...page(null), folds: { last, entries } }} data={data(build)} busy={false} onFold={() => {}} onStop={() => {}} onUndo={() => {}} />);

  it('lists each fold and retirement with Undo, and offers Fold now', () => {
    const markup = fold({ foldId: 'f', startedAt: '2026-10-02T00:00:00Z', endedAt: null, folded: 1, retired: 1, outcome: 'DONE' }, [folded, retired]);
    expect(markup).toContain('The last fold made 1 general rule');
    expect(markup).toContain(' · 1 unused rule retired');
    expect(markup).toContain('Folded m12, m13 into m40 · Extend existing tests');
    expect(markup).toContain('Retired m9 · Old ask');
    expect(markup.match(/>Undo<\/button>/g)).toHaveLength(2);
    expect(markup).toContain('Fold now</button>');
    expect(markup).toContain('Starts 1 run · merges rules that ask the same thing · Codex · Sol');
  });

  it('follows a running fold with its activity and Stop, keeping Undo', () => {
    const running: ContextBuildViewDto = { buildRequestSequence: 4, canStart: false, build: { kind: 'FOLD', requestKey: 'k', taskId: 'task', checkId: 'f',
      task: null, activeTurn: { cancellationRequestedAt: null }, pendingApprovals: 0, outcome: 'RUNNING', detail: null,
      activity: [{ at: '2026-10-02T00:00:00Z', text: 'Folded m12, m13 into m40 · Extend existing tests', tone: 'DONE' }] } };
    const markup = fold(null, [folded], running);
    expect(markup).toContain('Folding learned rules');
    expect(markup).toContain('>Stop</button>');
    expect(markup).not.toContain('Fold now</button>');
    expect(markup).toContain('>Undo</button>');
  });
});
