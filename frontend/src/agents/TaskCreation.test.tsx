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
import { AgentHomeView } from './AgentHome';
import { AgentTaskList, artifactsQuestion } from './AgentTasksView';
import { NO_AGENT_CAPABILITIES } from './capabilities';
import { previewTask } from './fixtures/previewBridge';
import { NO_EARLY_INPUT, type TaskStart } from './StartingAgentTask';
import type { ModelOptionDto, ModelProviderDto } from '../types';

const MODELS: ModelOptionDto[] = [
  { id: 'gpt-5.6-sol', name: '5.6 Sol', description: '', efforts: ['medium'], defaultEffort: 'medium', inputModalities: ['text', 'image'] },
];
const PROVIDERS: ModelProviderDto[] = [{
  id: 'codex', label: 'Codex', readiness: 'READY', version: null, diagnostic: '',
  capabilities: { ...NO_AGENT_CAPABILITIES, attachmentMediaTypes: ['image/png'] },
  models: MODELS, selectedModel: MODELS[0].id, selectedEffort: 'medium', }];
const props = {
  tasks: [{ ...previewTask('workspace-1', 'existing-task'), title: 'Existing task' }],
  loading: false,
  error: null as string | null,
  laneId: 'codex',
  providers: PROVIDERS,
  models: MODELS,
  selection: { model: MODELS[0].id, effort: 'medium' },
  draft: '  Review this screenshot  ',
  images: [{ id: 'draft-1', name: 'failure.png', url: 'blob:preview' }],
  blocker: null as string | null,
  busy: false,
  start: null as TaskStart | null,
  attaching: false,
  onDraftChange: () => {},
  onSelectProvider: () => {},
  onSelectModel: () => {},
  onCreate: () => {},
  onOpenTask: () => {},
  onAttach: () => {},
  onRemoveImage: () => {},
};

const starting = (overrides: Partial<TaskStart> = {}): Partial<typeof props> => ({
  busy: true, start: { phase: null, trouble: null, early: NO_EARLY_INPUT, onEarlyChange: () => {}, stopping: false, onStop: () => {}, onRetry: () => {}, onEdit: () => {}, ...overrides },
});

describe('asking Artifacts from Home', () => {
  const render = (draft: string, onAskArtifacts?: (question: string) => Promise<unknown>) => renderToStaticMarkup(
    <AgentHomeView {...props} draft={draft} images={[]} onAskArtifacts={onAskArtifacts} repository="shifting/shifting" onOpenReview={() => {}} onShowAll={() => {}} />);
  const ask = () => Promise.resolve();

  it('reads only a leading @artifacts as the question', () => {
    expect(artifactsQuestion('  @Artifacts What is a checkpoint? ')).toBe('What is a checkpoint?');
    expect(artifactsQuestion('@artifacts')).toBe('');
    for (const draft of ['Explain @artifacts', '@artifactsx why', 'user@artifacts.example']) expect(artifactsQuestion(draft)).toBeNull();
  });

  it('sends the question to Artifacts instead of creating a task', () => {
    const markup = render('@artifacts What is a checkpoint?', ask);
    expect(markup).toContain('aria-label="Ask in Artifacts"');
    expect(markup).toContain('Asks in a new Artifacts conversation');
    expect(markup).not.toContain('aria-label="Send — creates the task"');
    expect(render('@artifacts ', ask)).toMatch(/aria-label="Ask in Artifacts"[^>]*disabled/);
    expect(render('@artifacts What is a checkpoint?')).toContain('aria-label="Send — creates the task"');
  });
});

describe.each(['Home', 'Tasks'])('first-message feedback on %s', (surface) => {
  const render = (overrides: Partial<typeof props>) => renderToStaticMarkup(surface === 'Home'
    ? <AgentHomeView {...props} {...overrides} repository="shifting/shifting" onOpenReview={() => {}} onShowAll={() => {}} />
    : <AgentTaskList {...props} {...overrides} />);

  it('colors backport inline without an extra description or changing the message', () => {
    const draft = '@backport oss/repo #1234 to internal';
    const markup = render({ draft });
    expect(markup).not.toContain('class="agt-backport-hint"');
    expect(markup).toContain('<span class="agt-compose__keyword">@backport</span>');
    expect(markup).toContain(`>${draft}</textarea>`);
    expect(render({ draft: 'Explain the @backport feature' })).not.toContain('class="agt-backport-hint"');
  });

  it('shows the submitted message as the running task will, without the controls that create one', () => {
    const markup = render(starting());

    expect(markup).toContain('class="agt-user__bubble"');
    expect(markup).toContain('<div>Review this screenshot</div>');
    expect(markup).toContain('src="blob:preview" alt="failure.png"');
    expect(markup).toMatch(/class="task-bar__spin" role="img" aria-label="Working"/);
    expect(markup).toMatch(/<h1 class="task-bar__title is-provisional"[^>]*>Review this screenshot</);
    expect(markup).toMatch(/role="status"[^>]*>Starting</);
    expect(markup).toContain('5.6 Sol');
    expect(markup).not.toContain('Existing task');
    expect(markup).not.toContain('aria-label="Describe a task"');
    expect(markup).not.toContain('aria-label="Send — creates the task"');
    expect(markup).not.toContain('aria-label="Remove image failure.png"');
  });

  it('names the current step on one line and folds the steps under it', () => {
    const markup = render(starting({ phase: 'WORKTREE' }));

    expect(markup).toMatch(/role="status"[^>]*>Creating a branch and worktree</);
    expect(markup).toContain('aria-label="2 of 5 steps done"');
    expect(markup).not.toMatch(/<details[^>]*open/);
    expect([...markup.matchAll(/agt-plan__step is-([\w-]+)/g)].map(match => match[1]))
      .toEqual(['completed', 'completed', 'in-progress', 'pending', 'pending']);
    expect(render({ ...starting(), images: [] })).not.toContain('Saving');
  });

  it('asks for the repository’s sign-in as a task that needs the user', () => {
    const markup = render(starting({ phase: 'SIGN_IN' }));

    expect(markup).toMatch(/class="[^"]*task-bar__asks"[^>]*aria-label="Needs you"|aria-label="Needs you"[^>]*class="[^"]*task-bar__asks"/);
    expect(markup).toMatch(/role="status"[^>]*>Waiting for you to sign in</);
    expect(markup).toContain('open in your browser');
  });

  it('takes the next message while the task starts and keeps it in a row over the composer', () => {
    const field = /<textarea[^>]*aria-label="Message the agent"[^>]*>/;
    expect(render(starting()).match(field)?.[0]).not.toContain('disabled');
    expect(render(starting())).toMatch(/aria-label="Run next"[^>]*disabled/);
    const markup = render(starting({ early: { messages: ['Then run the tests'], draft: 'And open a PR' } }));
    expect(markup).toContain('title="Then run the tests"');
    expect(markup).toContain('aria-label="Remove from queue"');
    expect(markup).toContain('>And open a PR</textarea>');
    expect(markup).not.toMatch(/aria-label="Run next"[^>]*disabled/);
  });

  it('offers Stop until the start ends, and says when it is stopping', () => {
    const stop = /<button[^>]*aria-label="Stop starting this task"[^>]*>/;
    expect(render(starting({ phase: 'REPOSITORY' })).match(stop)?.[0]).not.toContain('disabled');
    const markup = render(starting({ phase: 'SIGN_IN', stopping: true }));
    expect(markup.match(stop)?.[0]).toContain('disabled');
    expect(markup).toMatch(/role="status"[^>]*>Stopping</);
    expect(markup).not.toContain('task-bar__asks');
    expect(render(starting({ trouble: { label: 'The task did not start', note: 'No', over: true } }))).not.toMatch(stop);
  });

  it('keeps a start that failed on its page with the reason and what to do', () => {
    const over = { label: 'The task did not start', note: 'Git could not reach the remote', over: true };
    const markup = render({ ...starting({ trouble: over }), busy: false });

    expect(markup).toContain('The task did not start');
    expect(markup).toMatch(/role="alert">Git could not reach the remote</);
    expect(markup).toContain('>Try again</button>');
    expect(markup).toContain('>Edit message</button>');
    expect(markup).not.toContain('task-bar__spin');
    expect(markup).not.toContain('<details');
    const agent = render({ ...starting({ trouble: { ...over, agent: true }, onRetry: undefined }), busy: false });
    expect(agent).toContain('>Pick another agent</button>');
    expect(agent).not.toContain('>Try again</button>');
  });

  it('keeps the draft editable while an attachment loads, without showing task startup', () => {
    const markup = render({ busy: true, attaching: true });

    expect(markup).toContain('aria-label="Describe a task"');
    expect(markup).toContain('>  Review this screenshot  </textarea>');
    expect(markup).not.toMatch(/<textarea[^>]*disabled/);
    expect(markup).toMatch(/aria-label="Send — creates the task"[^>]*disabled/);
    expect(markup).not.toContain('agt-starting');
    expect(markup).toMatch(/aria-label="Add files or work"[^>]*disabled/);
  });

  it('restores the original draft and images with the failure available for retry', () => {
    const markup = render({ busy: false, error: 'Unable to create the agent task' });

    expect(markup).toContain('role="alert">Unable to create the agent task</div>');
    expect(markup).toContain('>  Review this screenshot  </textarea>');
    expect(markup).toContain('src="blob:preview" alt="failure.png"');
    expect(markup).not.toMatch(/<textarea[^>]*disabled/);
    expect(markup).toContain('aria-label="Send — creates the task"');
    expect(markup).not.toMatch(/aria-label="Send — creates the task"[^>]*disabled/);
    expect(markup).toContain('aria-label="Remove image failure.png"');
    expect(markup).not.toMatch(/aria-label="Remove image failure.png"[^>]*disabled/);
    expect(markup).not.toContain('agt-starting');
  });
});
