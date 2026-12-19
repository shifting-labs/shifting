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
import { isPrivate, timelineEvent } from './timelineEvent';

const row = (id: string, label: string, text = '') => ({ id, at: '2026-12-18T09:00:00Z', label, text });

describe('timelineEvent', () => {
  it('writes requests and answers as actor, verb and a quote', () => {
    expect(timelineEvent(row('request:t1:1', 'You asked the dev agent', 'Retry the 503s'))).toEqual(
      { icon: 'ask', tone: 'neutral', actor: 'You', action: 'asked Dev agent', attachment: { kind: 'quote', text: 'Retry the 503s' } });
    expect(timelineEvent(row('finished:t1', 'Dev agent', 'Done.'))).toMatchObject({ actor: 'Dev agent', action: 'answered' });
    expect(timelineEvent(row('finished:t1', 'Review finished', 'One finding'))).toMatchObject({ actor: 'Reviewer', action: 'finished a private review' });
  });

  it('records decisions with their outcome and the command as code', () => {
    expect(timelineEvent(row('resolved:a1', 'You answered', 'Keep the old name'))).toEqual(
      { icon: 'decided', tone: 'decision', actor: 'You', action: 'decided', attachment: { kind: 'decision', answer: 'Keep the old name' } });
    expect(timelineEvent(row('resolved:a1', 'Allowed once', 'git push origin main\nmore'))).toMatchObject(
      { tone: 'decision', action: 'allowed a command once', attachment: { kind: 'code', text: 'git push origin main' } });
    expect(timelineEvent(row('resolved:a1', 'Allowed by CI fixes', 'mvn verify'))).toMatchObject(
      { tone: 'neutral', action: 'Your rule CI fixes allowed a command automatically' });
    expect(timelineEvent(row('resolved:a1', 'Denied', 'rm -rf build'))).toMatchObject({ icon: 'denied', action: 'denied a command' });
  });

  it('names whom a private question went to', () => {
    const asked = (id: string, text: string) => timelineEvent(row(id, 'You asked privately', text));
    expect(asked('talk:m1', 'Is this safe?')).toMatchObject({ actor: 'You', action: 'asked Assistant', attachment: { text: 'Is this safe?' } });
    expect(asked('talk:m1', '@dev Is this safe?')).toMatchObject({ action: 'asked Dev agent', attachment: { text: 'Is this safe?' } });
    expect(asked('discussion:d1:m1', 'Is this safe?')).toMatchObject({ action: 'asked Dev agent' });
    expect(asked('review-message:m1', 'Is this safe?')).toMatchObject({ action: 'asked Reviewer' });
  });

  it('tells what only the user sees from what they did on the pull request', () => {
    const shown = (id: string, label: string) => isPrivate(row(id, label, 'words'));
    expect([shown('request:t1:1', 'You asked the dev agent'), shown('talk:m1', 'Assistant · Private reply'), shown('decision:1', 'You answered')]).toEqual([true, true, true]);
    expect([shown('decision:1', 'Reply sent'), shown('agenda:1', 'Mention')]).toEqual([false, false]);
  });

  it('folds a task step into its commands and keeps unknown rows readable', () => {
    expect(timelineEvent(row('activity:b1', 'Ran 2 commands', 'npm test\n\ngit status'))).toMatchObject(
      { actor: 'Dev agent', action: 'ran 2 commands', attachment: { kind: 'commands', lines: ['npm test', 'git status'] } });
    expect(timelineEvent(row('notice-42', 'CI failed', 'unit tests'))).toEqual(
      { icon: 'stopped', tone: 'destructive', action: 'CI failed', attachment: { kind: 'quote', text: 'unit tests' } });
    expect(timelineEvent(row('talk:m1', 'Assistant · Private reply', 'Yes'))).toMatchObject({ icon: 'assistant', tone: 'brand', actor: 'Assistant' });
  });
});
