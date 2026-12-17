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
import { renderToStaticMarkup } from 'react-dom/server';
import { jiraLocation, jiraRoute } from './contracts';
import { jiraAttentionItems } from './attention';
import { JiraIssueActions } from './JiraHost';
import { jiraConnection, jiraIssue } from './fixtures/jira';
import { askTicket, ticketSite } from './askTicket';
import { parseAgentTask } from '../agents/contracts';
import { createTaskCreationTracker } from '../agents/model';
import type { AgentTaskDefaultsDto } from '../types';
import fixture from '../agents/fixtures/agent-contracts-v1.json';

const source = { connectionId: jiraIssue.connectionId, cloudId: jiraIssue.cloudId, issueId: jiraIssue.id, key: jiraIssue.key,
  title: jiraIssue.title, body: jiraIssue.body, updatedAt: jiraIssue.updatedAt };
describe('Jira development', () => {
  it('offers Ask only a unique connected account for the exact Jira page read at send time', () => {
    const url = jiraIssue.url;
    const page = { url, loading: false, error: null };
    const other = { ...jiraConnection, id: 'other' };
    expect(askTicket(page, [jiraConnection, other])).toBeNull();
    expect(askTicket(page, [{ ...jiraConnection, state: 'error' }])).toBeNull();
    expect(askTicket({ ...page, private: true }, [jiraConnection])).toBeNull();
    expect(askTicket({ ...page, error: 'Failed' }, [jiraConnection])).toBeNull();
    expect(askTicket({ ...page, url: url.replace('https:', 'http:') }, [jiraConnection])).toBeNull();
    expect(askTicket({ ...page, url: url.replace('.net', '.net.example.com') }, [jiraConnection])).toBeNull();
    const ticket = askTicket(page, [jiraConnection, { ...other, duplicateOf: jiraConnection.id }]);
    expect(ticketSite(ticket, { url, title: '', read: 'PART' })).toEqual({ connectionId: jiraIssue.connectionId, cloudId: jiraIssue.cloudId });
    for (const read of ['LEFT_OUT', 'SIGN_IN', 'NOT_LOADED', 'PDF'] as const) expect(ticketSite(ticket, { url, title: '', read })).toBeUndefined();
    expect(ticketSite(ticket, null)).toBeUndefined();
    expect(ticketSite(ticket, { url: url + '0', title: '', read: 'WHOLE' })).toBeUndefined();
  });
  it('preserves source identity across routes and separates sites in attention', () => {
    const location = { connectionId: 'with / spaces', cloudId: 'site?other', issueId: '1007' };
    expect(jiraLocation(jiraRoute(location))).toEqual(location);
    expect(jiraRoute(undefined, 'workspace / one')).toBe('#/workspaces/workspace%20%2F%20one/jira');
    expect(jiraLocation(jiraRoute(location, 'workspace / one'))).toEqual(location);
    expect(jiraLocation(jiraRoute(undefined, 'workspace'))).toBeNull();
    expect(jiraLocation('#/workspaces/workspace/issues?connectionId=c&cloudId=s&issueId=i')).toBeNull();
    expect(jiraLocation('#/home')).toBeNull();
    expect(jiraRoute(source)).not.toContain('body=');
    expect(jiraRoute(source)).not.toContain('title=');
    const items = jiraAttentionItems([jiraIssue, { ...jiraIssue, cloudId: 'other' }, { ...jiraIssue, id: 'epic', isEpic: true }, { ...jiraIssue, id: 'parent', hasChildren: true }, { ...jiraIssue, id: 'linked', task: { id: 'task', workspaceId: 'ws' } }]);
    expect(items.map(item => item.key)).toEqual(['jira:site:1007', 'jira:other:1007', 'jira:site:epic', 'jira:site:parent', 'jira:site:linked']);
    expect(items.map(item => item.canStartDevelopment)).toEqual([true, true, false, false, false]);
    expect(items[0].reference).toBe('ENG-1007');
  });
  it('uses a selected Epic icon and cannot run parents', () => {
    const markup = renderToStaticMarkup(<JiraIssueActions issue={{ ...jiraIssue, isEpic: true }} onEpic={() => {}} onStart={() => {}} />);
    expect(markup).toContain('jira-epic-active');
    expect(markup).toContain('aria-pressed="true"');
    expect(markup).not.toContain('Use agent to develop');
    expect(renderToStaticMarkup(<JiraIssueActions issue={{ ...jiraIssue, status: { id: 'done', name: 'Done', category: 'done' } }} onEpic={() => {}} onStart={() => {}} />)).not.toContain('Use agent to develop');
    expect(renderToStaticMarkup(<JiraIssueActions issue={{ ...jiraIssue, hasChildren: true }} onEpic={() => {}} onStart={() => {}} />)).not.toContain('Use agent to develop');
  });
  it('strips unknown task source data', () => {
    const taskSource = { ...source, url: jiraIssue.url, initialTurnId: 'turn', instructions: 'Implement the ticket', internalSecret: 'not-for-renderer' };
    const parsed = parseAgentTask({ ...fixture.task, jiraSource: taskSource });
    expect(parsed.jiraSource).not.toHaveProperty('internalSecret');
  });

  it('keeps an ambiguous create request stable and renews identity when the source changes', () => {
    let next = 0;
    const tracker = createTaskCreationTracker(() => `id-${++next}`);
    const defaults: AgentTaskDefaultsDto = { model: 'codex', effort: null, permissionPolicy: 'AUTO' };
    const first = tracker.requestFor('workspace', 'Implement this', 'codex', defaults, [], undefined, undefined, source);
    expect(tracker.requestFor('workspace', 'Implement this', 'codex', defaults, [], undefined, undefined, source)).toBe(first);
    expect(tracker.requestFor('workspace', 'Implement this', 'codex', defaults, [], undefined, undefined, { ...source, updatedAt: 'new' }).taskId).not.toBe(first.taskId);
  });
});
