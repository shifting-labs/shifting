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
import { jiraIssueLocation } from '../jira/contracts';
import { Button } from '@shifting/ui/slate';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { PanelRightClose, PanelRightOpen } from 'lucide-react';
import AttentionList from './AttentionList';
import HomeComposer from '../assistant/HomeComposer';
import TaskPills from '../assistant/TaskPills';
import { openAssistant } from '../assistant/model';
import { useMedalMoment } from '../assistant/Growth';
import { useGrowth } from '../assistant/useGrowth';
import { useRecap } from '../assistant/useRecap';
import {
  pullReferenceRoute,
  pullRoute,
  saveHandled,
  type AttentionItem,
} from './attention';
import UpFront from './UpFront';
import { AskContext, askAfter, type Ask, type AskEvent } from './askInCard';
import type { AppNotice } from '../notices/contracts';
import { AllMyWork } from './MyWork';
import { publishShownWork, useMyWork } from './useMyWork';
import { isOwnWork } from './work';
import { todayKeys } from './today';
import { useTodayAgenda } from './useTodayAgenda';
import { useHandled } from './useHandled';
import { zoomReference } from '../githubReference';
import { workspaceAgentTaskRoute } from '../workspaces/model';

type Props = {
  onSelectRepo: (owner: string, repo: string, prNumber?: number) => void;
  onStartIssue?: (workspaceId: string, issueNumber: number) => void;
  /** Shows All my work in place of Home: the same reads, so moving between the two re-reads nothing. */
  allWork?: boolean;
  /** The Assistant can be messaged from Home. */
  assistantChat?: boolean;
  /** Whether the Assistant's dock shows beside Home. */
  assistantDocked?: boolean;
  /** Opens or closes the Assistant's dock. */
  onToggleAssistant?: () => void;
  /** What waits on the user, for the Up front window's Decide; null until the first read. */
  notices?: AppNotice[] | null;
};

function HomePage({
  onSelectRepo,
  onStartIssue,
  allWork = false,
  assistantChat = false,
  assistantDocked = false,
  onToggleAssistant,
  notices = null,
}: Props) {
  const { profile, workspaceError, candidates, work, jiraError, attentionError, issueAttentionError } = useMyWork({ ended: allWork });
  useEffect(() => publishShownWork(allWork ? null : work), [allWork, work]);
  useEffect(() => () => publishShownWork(null), []);
  // The card Home's composer moved into, if any.
  const [askId, setAskId] = useState<string | null>(null);
  const moveAsk = useCallback((event: AskEvent) => setAskId(current => askAfter(current, event)), []);
  const leaveAsk = useCallback(() => moveAsk({ type: 'leave' }), [moveAsk]);
  const ask = useMemo<Ask>(() => ({ id: askId, move: moveAsk, enter: id => moveAsk({ type: 'enter', id }), leave: leaveAsk,
    viewer: profile === null ? null : { login: profile.login, avatarUrl: profile.avatarUrl } }), [askId, moveAsk, leaveAsk, profile]);
  // Esc brings the composer back to Home, unless a layer over Home answers it first.
  useEffect(() => {
    if (askId === null) return;
    const back = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented || document.querySelector('[role="dialog"][aria-modal="true"], .zoom-card') !== null) return;
      event.preventDefault();
      setAskId(null);
      if (document.activeElement instanceof HTMLElement) document.activeElement.blur();
    };
    window.addEventListener('keydown', back);
    return () => window.removeEventListener('keydown', back);
  }, [askId]);
  const handled = useHandled();
  const today = useTodayAgenda();
  const { recap, rate } = useRecap(today.agenda);
  const { growth, see } = useGrowth();
  const moment = useMedalMoment(growth, see, medal => openAssistant({ view: 'growth', medal }));
  // Last week on its first look, else this week so far, as the Assistant's week view shows it.
  const onToday = useMemo(() => todayKeys(today.agenda), [today.agenda]);

  const login = profile?.login;

  // Needs attention keeps what others ask of you; your own work, and anything My work already lists, stays there.
  const skipOwn = useMemo(() => {
    const listed = new Set(work.flatMap(item => item.keys));
    return (item: AttentionItem) => isOwnWork(item, login ?? null) || listed.has(item.key.toLowerCase());
  }, [login, work]);

  if (allWork) {
    return (
      <div className="home-page">
        <main className="home-main">
          {jiraError && <div className="ws-error" role="alert">{jiraError}</div>}
          {attentionError && <div className="ws-error" role="alert">Unable to load PR attention: {attentionError}</div>}
          {issueAttentionError && <div className="ws-error" role="alert">{issueAttentionError}</div>}
          <AllMyWork items={work} onDecision={() => openAssistant({ view: 'decision' })} />
        </main>
      </div>
    );
  }

  const panelTip = assistantDocked ? 'Close the panel' : 'Open the panel';
  return (
    <div className="home-page">
      <main className="home-main is-window">
      <div className="home-top">
        {onToggleAssistant !== undefined && (
          <Button variant="ghost" size="icon" type="button" aria-label={panelTip} aria-expanded={assistantDocked} title={`${panelTip} (⌘J)`} onClick={onToggleAssistant}>
            {assistantDocked ? <PanelRightClose aria-hidden="true" /> : <PanelRightOpen aria-hidden="true" />}
          </Button>
        )}
      </div>
      {jiraError && <div className="ws-error" role="alert">{jiraError}</div>}
      <AskContext.Provider value={ask}>
      <div className="mw-home">
        {moment.node}
        <UpFront notices={notices} today={today} recap={recap} rate={rate} work={work} attention={candidates}
          onGrowth={() => openAssistant({ view: 'growth' })} />
        {assistantChat && <HomeComposer away={askId === null ? undefined : leaveAsk} />}
        {assistantChat && <TaskPills />}
      </div>
      </AskContext.Provider>

      {attentionError && <div className="ws-error" role="alert">Unable to load PR attention: {attentionError}</div>}
      {issueAttentionError && <div className="ws-error" role="alert">{issueAttentionError}</div>}
      <AttentionList
        candidates={candidates}
        skip={skipOwn}
        todayKeys={onToday}
        handled={handled}
        viewerLogin={login ?? null}
        onHandledChange={saveHandled}
        onOpen={item => {
          if (item.task) { window.location.hash = workspaceAgentTaskRoute(item.task.dto.workspaceId, item.task.dto.id); return; }
          if (item.jira) { zoomReference({ kind: 'jira', ...jiraIssueLocation(item.jira) }); return; }
          if (item.type === 'issue' && item.workspaceId !== null) {
            zoomReference({ kind: 'issue', repo: item.repo, number: item.number, workspaceId: item.workspaceId });
            return;
          }
          if (item.type === 'pr' && pullRoute(item) !== undefined) {
            zoomReference({ kind: 'pull', repo: item.repo, number: item.number, ...pullReferenceRoute(item) });
            return;
          }
          const slash = item.repo.indexOf('/');
          onSelectRepo(item.repo.slice(0, slash), item.repo.slice(slash + 1), item.number);
        }}
        onStartIssue={item => {
          if (item.jira) { zoomReference({ kind: 'jira', ...jiraIssueLocation(item.jira), start: true }); return; }
          if (item.workspaceId !== null) onStartIssue?.(item.workspaceId, item.number);
        }}
      />

      {workspaceError && <div className="ws-error" role="alert">{workspaceError}</div>}
      </main>
    </div>
  );
}

export default HomePage;
