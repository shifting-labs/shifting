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
import { describe, expect, it } from 'vitest';
import { startupSteps } from './AgentTasksView';

describe('startupSteps', () => {
  it('shows the repository sign-in only while the first message waits for it', () => {
    const labels = (phase: Parameters<typeof startupSteps>[0]) => startupSteps(phase, 'Codex', false).map((step) => `${step.state} ${step.label}`);
    expect(labels('SIGN_IN').slice(-2)).toEqual(['current Waiting for your sign-in in the browser', 'pending Starting Codex and sending your message']);
    expect(labels('SESSION').join('\n')).not.toContain('sign-in');
    expect(labels('SESSION').at(-1)).toBe('current Starting Codex and sending your message');
  });
});
