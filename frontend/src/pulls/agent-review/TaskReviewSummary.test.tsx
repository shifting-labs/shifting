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
import { parseAgentTask } from '../../agents/contracts';
import taskFixture from '../../agents/fixtures/agent-contracts-v1.json';
import type { WorktreeChangesDto } from '../code-tests/contracts';
import type { AgentReviewDto } from './contracts';
import { reviewFixture, runningReviewFixture } from './fixtures/review';
import { TaskReviewColumn, type TaskReview } from './TaskReviewSummary';

const task = parseAgentTask(taskFixture.task);
const source: WorktreeChangesDto = { branch: 'feature', baseSha: 'a'.repeat(40), headSha: 'b'.repeat(40), baseLabel: 'main', scope: 'COMMITTED',
  selectedCommit: null, sourceFingerprint: null, truncated: false, staged: [], unstaged: [], untracked: [],
  commits: [{ sha: 'b'.repeat(40), parentSha: 'a'.repeat(40), message: 'Fix configuration', author: null, authoredAt: null }], files: [] };

function state(review: AgentReviewDto | null, overrides: Partial<TaskReview> = {}): TaskReview {
  return { review, loading: false, error: null, source, starting: false, unavailable: null, changeReview: () => {}, retry: () => {},
    start: async () => {}, ...overrides };
}

const section = (value: TaskReview) => renderToStaticMarkup(<TaskReviewColumn task={task} state={value} viewer={null} brief={undefined}
  options={{ workspaceId: 'workspace-1', onNavigateToChanges: () => {} }} />);

describe('the agent review on a development task Summary', () => {
  it('offers Review changes beside the committed range before any review exists', () => {
    const html = section(state(null));
    expect(html).toContain('<span>Review</span>');
    expect(html).toContain('title="Includes committed, staged, unstaged, and new files in this working copy.">main → bbbbbbb</span>');
    expect(html).toContain('Review changes</button>');
    expect(section(state(null, { unavailable: 'The development task is closed' }))).toMatch(/disabled=""[^>]*>Review changes<\/button>/);
  });

  it('allows review when all changes are uncommitted', () => {
    const html = section(state(null, { source: { ...source, commits: [] } }));
    expect(html).toContain('Review changes</button>');
    expect(html).not.toMatch(/disabled=""[^>]*>Review changes<\/button>/);
  });

  it('shows the running pass and Stop while the reviewer works, with no panel opened for it', () => {
    const review: AgentReviewDto = { ...runningReviewFixture(), number: null };
    const html = section(state(review));
    expect(html).toMatch(/<span class="sm-tile is-info"><span class="agr-spinner"[^>]*><\/span><\/span><span class="sm-ell">Reviewing<\/span><span class="sm-dim sm-small sm-ell">pass 3 of 3<\/span>/);
    expect(html).toContain('Stop</button>');
    expect(html).toContain('1 provisional');
    expect(html).not.toContain('aria-label="Review activity"');
  });

  it('shows a finished review under the same head the reviewer page shows', () => {
    const review = reviewFixture({ observedHeadSha: source.headSha, runs: [{ ...reviewFixture().runs[0], headSha: source.headSha }] });
    const html = section(state(review));
    expect(html).toContain('class="agr-pane sm-review sm-col"');
    expect(html).toContain('<span class="sm-local__more"> · never posted</span>');
    expect(html).toContain('<span class="sm-ell">Reviewed</span>');
    expect(html).toContain('Review again</button>');
    for (const severity of ['Critical', 'Medium', 'Low']) expect(html).toContain(`title="1 ${severity} · open. Click to show only these."`);
    // The brief explains the change, not the review, and one round needs no picker.
    expect(html).not.toContain('aria-label="What changed"');
    expect(html).not.toContain('rh__round');
    expect(html).not.toContain('data-review-card=');
    expect(html.match(/data-finding-id=/g)).toHaveLength(3);
  });

  it('offers to review the latest when the developer moved past the reviewed head', () => {
    const html = section(state(reviewFixture()));
    expect(html).toContain('<span class="sm-ell">New commits</span>');
    expect(html).toContain('title="Reviewed d9a0c41. The pull request is now at bbbbbbb."');
    expect(html).toContain('Review latest</button>');
  });

  it('shows a reviewer that waits for the running developer, with nothing to start', () => {
    const review: AgentReviewDto = { ...reviewFixture(), sourceTaskId: 'task-1', number: null, runs: [], findings: [], followUpPaused: false, activeTurn: null };
    const html = section(state(review));
    expect(html).toContain('<span class="sm-ell">Waiting for developer</span>');
    expect(html).not.toContain('Start review</button>');
    expect(html).not.toContain('Review again</button>');
    // Ending it stays one menu away.
    expect(html).toContain('aria-label="More review actions"');
  });
});
