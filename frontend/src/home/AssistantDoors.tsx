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
import { useEffect, type ReactNode } from 'react';
import { GitPullRequestArrow, Inbox, LoaderCircle, PanelRightClose, PanelRightOpen, Pin, Sprout } from 'lucide-react';
import { openAssistant, type AssistantView } from '../assistant/model';
import { defaultPanelTab, pickPanelTab, publishPanelDefault, togglePanelPin, usePanelTabs, type PanelTab } from '../assistant/panelTabs';
import type { AgendaDto, AgendaItemDto, LatelyDto } from '../types';
import { WORK_LANES, type WorkItem } from './work';
import '../css/lately.css';

const SHADES = ['var(--fg-link)', 'color-mix(in srgb, var(--fg-link) 70%, transparent)', 'color-mix(in srgb, var(--fg-link) 45%, transparent)'];

/** The Lately strip: the three largest areas in shades of blue and the rest of the work grey; grey alone before any work. */
export function shareStrip(lately: LatelyDto | null): { flex: number; color: string }[] {
  const top = (lately?.areas ?? []).slice(0, 3).filter(area => area.share > 0);
  const segments = top.map((area, index) => ({ flex: area.share, color: SHADES[index] }));
  const rest = 100 - top.reduce((sum, area) => sum + area.share, 0);
  return rest > 0 || segments.length === 0 ? [...segments, { flex: Math.max(rest, 1), color: 'var(--assistant-line)' }] : segments;
}

/** Reviews waiting on the user among today's open picks. */
export function reviewsWaiting(agenda: AgendaDto | null): number {
  const review = (item: AgendaItemDto) => item.status === 'open' && (item.action === 'review' || item.action === 're_review');
  return (agenda?.items.filter(review).length ?? 0) + (agenda?.waiting ?? []).filter(entry => review(entry.item)).length;
}

/** The view each panel tab opens in the Assistant. */
const VIEWS: Record<PanelTab, AssistantView> = { mywork: 'mywork', running: 'running', lately: 'all', assistant: 'assistant', growth: 'growth' };

/** Shows a tab in the Assistant's panel, as the user's pick. */
export function openPanelTab(tab: PanelTab): void {
  pickPanelTab(tab);
  openAssistant({ view: VIEWS[tab] });
}

const PIN_TIPS = {
  on: 'Fixed: the panel stays on the tab you pick, even when tasks start or finish. Click to switch back to Auto.',
  off: 'Auto: the panel switches to Running while tasks run, then back to your tab, or to My work or Lately. Click to fix the panel on the selected tab.',
};

/**
 * The panel's tabs over Home's composer: My work, Running while tasks run, Lately and Growth, each a pill with a small picture and a count
 * where one helps. The tab the panel shows is marked; the pin fixes it there, and the last button folds or unfolds the panel. Today stays in
 * Up front.
 */
export function PanelTabRow({ shown, pinned, running, lately, agenda, work, onPick, onPin, panelOpen = false, onTogglePanel }: {
  shown: PanelTab;
  pinned: boolean;
  running: number;
  lately: LatelyDto | null;
  agenda: AgendaDto | null;
  work: WorkItem[];
  onPick: (tab: PanelTab) => void;
  onPin: () => void;
  panelOpen?: boolean;
  /** Folds or unfolds the panel; absent while the panel cannot show. */
  onTogglePanel?: () => void;
}) {
  const reviews = reviewsWaiting(agenda);
  const lanes = WORK_LANES.filter(lane => work.some(item => item.lane === lane.id));
  const door = (tab: PanelTab, tip: string, picture: ReactNode, label: string, count: ReactNode = null) => (
    <button key={tab} type="button" role="tab" aria-selected={shown === tab} className={`assistant-door${shown === tab ? ' is-on' : ''}`} data-door={tab}
      title={shown === tab && pinned ? `${tip} · fixed` : tip} onClick={() => onPick(tab)}>
      {picture}{label}{count}
    </button>
  );
  return (
    <div className="assistant-doors">
      <div className="assistant-doors__tabs" role="tablist" aria-label="Assistant panel views">
        {lanes.length > 0
          ? door('mywork', `My work: ${lanes.map(lane => lane.name).join(' · ')}. The panel’s default view.`,
            <span className="assistant-door__dots" aria-hidden="true">{lanes.map(lane => <span key={lane.id} className={`mw-dot is-${lane.id}`} />)}</span>,
            'My work', <span className="assistant-door__count">{work.length}</span>)
          : door('mywork', 'My work: nothing open', <Inbox size={13} className="assistant-door__icon" aria-hidden="true" />, 'My work')}
        {running > 0 && door('running', 'Running: step-by-step details. The panel switches here while tasks run, then back to your last pick.',
          <LoaderCircle size={13} className="assistant-door__spin" aria-hidden="true" />, 'Running', <span className="assistant-door__count">{running}</span>)}
        {door('lately', `This week, then your areas over 14 days${reviews > 0 ? `; ${reviews} ${reviews === 1 ? 'review waits' : 'reviews wait'} on you` : ''}`,
          <span className="assistant-door__strip" aria-hidden="true">
            {shareStrip(lately).map((segment, index) => <span key={index} style={{ flex: `${segment.flex} 1 0`, background: segment.color }} />)}
          </span>,
          'Lately', reviews > 0 && <span className="assistant-door__count is-reviews"><GitPullRequestArrow size={12} aria-hidden="true" />{reviews}</span>)}
        {door('growth', 'Growth: every area over time, with medals', <Sprout size={13} className="assistant-door__growth" aria-hidden="true" />, 'Growth')}
      </div>
      <button type="button" className="assistant-doors__pin" aria-pressed={pinned} aria-label={pinned ? 'Unfix the panel tab' : 'Fix the panel tab'}
        title={pinned ? PIN_TIPS.on : PIN_TIPS.off} onClick={onPin}>
        <Pin size={14} aria-hidden="true" />
      </button>
      {onTogglePanel !== undefined && (
        <button type="button" className="assistant-doors__panel" aria-expanded={panelOpen} aria-label={panelOpen ? 'Fold the panel' : 'Unfold the panel'}
          title={panelOpen ? 'Fold the panel (⌘J)' : 'Unfold the panel (⌘J)'} onClick={onTogglePanel}>
          {panelOpen ? <PanelRightClose size={15} aria-hidden="true" /> : <PanelRightOpen size={15} aria-hidden="true" />}
        </button>
      )}
    </div>
  );
}

/** Home's row of the Assistant panel's tabs, on the tabs the dock shares. */
export default function AssistantDoors({ lately, agenda, work, panelOpen, onTogglePanel }: {
  lately: LatelyDto | null;
  agenda: AgendaDto | null;
  work: WorkItem[];
  panelOpen?: boolean;
  onTogglePanel?: () => void;
}) {
  const { shown, running, tabs } = usePanelTabs();
  const fallback = defaultPanelTab(work.length);
  useEffect(() => { publishPanelDefault(fallback); }, [fallback]);
  return <PanelTabRow shown={shown} pinned={tabs.pinned} running={running} lately={lately} agenda={agenda} work={work} onPick={openPanelTab} onPin={togglePanelPin}
    panelOpen={panelOpen} onTogglePanel={onTogglePanel} />;
}
