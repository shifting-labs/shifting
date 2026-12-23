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
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { AgentTaskDto } from '../types';
import { previewTask } from './fixtures/previewBridge';
import type { AgentBridgePort } from './model';
import PickedText from './PickedText';
import { deliverEarlyInput, startupSteps, type EarlyInput } from './StartingAgentTask';

const prepared = vi.hoisted(() => vi.fn());
vi.mock('./preparedInput', () => ({ prepareAgentInput: prepared }));
afterEach(() => { prepared.mockClear(); });

describe('startupSteps', () => {
  const labels = (phase: Parameters<typeof startupSteps>[0], images = 0) => startupSteps(phase, 'Codex', images).map(step => `${step.state} ${step.label}`);

  it('places every step around the reported one, with none current before the first report', () => {
    expect(labels('WORKTREE', 2)).toEqual(['completed Checking Codex', 'completed Getting the latest commits', 'in-progress Creating a branch and worktree',
      'pending Saving 2 pictures', 'pending Sending your message']);
    expect(labels(null)).toEqual(['pending Checking Codex', 'pending Getting the latest commits', 'pending Creating a branch and worktree', 'pending Sending your message']);
  });

  it('shows the repository sign-in only while the first message waits for it', () => {
    expect(labels('SIGN_IN').slice(-2)).toEqual(['in-progress Waiting for you to sign in', 'pending Sending your message']);
    expect(labels('SESSION').join('\n')).not.toContain('sign in');
  });
});

describe('deliverEarlyInput', () => {
  const task = { ...previewTask('workspace-1', 'task-1'), mutationClaim: { kind: 'TURN' } } as AgentTaskDto;
  const deliver = async (input: EarlyInput, queue: (message: string) => void) => {
    const bridge = { getAgentTask: async () => task, queueAgentInput: async ({ message }: { message: string }) => queue(message) } as unknown as AgentBridgePort;
    await deliverEarlyInput(bridge, task, { input });
  };

  it('lines up each message in order behind the first turn and hands over the unfinished words', async () => {
    const queued: string[] = [];
    await deliver({ messages: ['Then run the tests', 'Then open a PR'], draft: ' And also ' }, message => queued.push(message));
    expect(queued).toEqual(['Then run the tests', 'Then open a PR']);
    expect(prepared.mock.calls).toEqual([['task-1', 'And also']]);
  });

  it('keeps every message that could not be lined up in the task’s composer', async () => {
    const queued: string[] = [];
    await deliver({ messages: ['First', 'Second', 'Third'], draft: 'Typing' }, message => {
      if (message === 'Second') throw new Error('Refused');
      queued.push(message);
    });
    expect(queued).toEqual(['First']);
    expect(prepared.mock.calls).toEqual([['task-1', 'Second\n\nThird\n\nTyping']]);
  });

  it('runs nothing behind a turn the user stopped', async () => {
    await deliverEarlyInput({} as AgentBridgePort, task, { input: { messages: ['Then run the tests'], draft: 'Typing' } }, false);
    expect(prepared.mock.calls).toEqual([['task-1', 'Then run the tests\n\nTyping']]);
  });

  it('leaves the task’s composer alone when nothing was typed', async () => {
    await deliver({ messages: [], draft: '  ' }, () => {});
    expect(prepared).not.toHaveBeenCalled();
  });
});

it('colors only the command a message opens with', () => {
  const html = (text: string) => renderToStaticMarkup(<PickedText text={text} />);
  expect(html('/contribute bug')).toBe('<span class="agt-compose__keyword">/contribute</span> bug');
  for (const text of ['Explain /contribute', '/contributed', '/usr/bin is full']) expect(html(text)).toBe(text);
});
