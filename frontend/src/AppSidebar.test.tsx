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
import AppSidebar, { WindowBar, type AppPage } from './AppSidebar';
import { APP_NAVIGATION_SHORTCUTS } from './appNavigation';
import { publishWorkCount } from './home/workCount';
import { placeLabel, RailPlaces, RailTools, railPlaces } from './RailPlaces';
import WorkspaceBar from './workspaces/WorkspaceBar';
import { loadPinned, openPinned, PINNED_CHANGED, setPinned, type PinnedItem } from './home/pinned';
import { ZOOM_REFERENCE } from './githubReference';
import { OPEN_AS_PAGE, saveWorkListOpening } from './workListOpening';
import type { WorkspaceDto } from './types';
import type { WorkspaceTab } from './workspaces/model';

const WORKSPACE = {
  id: 'ws-1',
  name: 'owner/repository',
  selectedOwner: 'owner',
  selectedRepo: 'repository',
  monitoredOwner: 'owner',
  monitoredRepo: 'repository',
  hostingServer: { provider: 'GITHUB', webBaseUrl: 'https://github.com', apiBaseUrl: 'https://api.github.com' }, localRepositoryPath: '/managed/ws-1/repository',
  topology: 'DIRECT',
} as unknown as WorkspaceDto;

function render(workspace: WorkspaceDto | null, { settings = false }: { settings?: boolean } = {}) {
  return renderToStaticMarkup(
    <AppSidebar onOpenRecent={vi.fn()} pane={{ width: 320, resizing: false, startResize: () => {} }}
      workspace={workspace}
      settings={settings ? {
        section: 'models',
        github: true,
        workspaces: [WORKSPACE],
        workspaceId: 'ws-1',
        onSection: vi.fn(),
        onWorkspace: vi.fn(),
        onExit: vi.fn(),
      } : undefined}
    />,
  );
}

/** The column's places and tools, as App passes them. */
function column(current: AppPage | null, { githubConnected = true, jiraConnected = false, googleConnected = false } = {}) {
  return renderToStaticMarkup(<>
    <RailPlaces current={current} onNavigate={vi.fn()} githubConnected={githubConnected} jiraConnected={jiraConnected} googleConnected={googleConnected} />
    <RailTools current={current} onNavigate={vi.fn()} githubConnected={githubConnected} />
  </>);
}

/** Rows are counted by their shared class, which is the point of the shape. */
function rowCount(markup: string): number {
  return markup.split('class="app-sidebar__item').length - 1;
}

/** The titles of a work-list group's items, in order. */
function workTitles(markup: string, group: string): string[] {
  const section = markup.split(`aria-label="${group}">`)[1]?.split('</section>')[0] ?? '';
  return [...section.matchAll(/class="slate-witem-text">([^<]+)</g)].map(match => match[1]);
}

function navLabels(markup: string, label: string): string[] {
  const nav = markup.split(`aria-label="${label}">`)[1]?.split('</nav>')[0] ?? '';
  return [...nav.matchAll(/<button[^>]*aria-label="([^"]+)"/g)].map(match => match[1]);
}

describe('workspace bar', () => {
  const bar = (tab: WorkspaceTab, { relatedWorkspaceId = null as string | null, tasksWaiting = 0 } = {}) => renderToStaticMarkup(
    <WorkspaceBar workspace={WORKSPACE} tab={tab} relatedWorkspaceId={relatedWorkspaceId} tasksWaiting={tasksWaiting} onSelectTab={vi.fn()} />);

  it('lists the tabs over the page and lights Work items for Jira too', () => {
    expect(navLabels(bar('home'), 'Workspace navigation')).toEqual(['Overview', 'Tasks', 'Pull requests', 'Work items', 'Commits', 'Memory', 'Artifacts']);
    expect(bar('home')).toContain('aria-current="page" aria-label="Overview"');
    expect(bar('issues')).toContain('aria-current="page" aria-label="Work items"');
    expect(bar('jira')).toContain('aria-current="page" aria-label="Work items"');
    expect(bar('home', { relatedWorkspaceId: 'ws-2' })).not.toContain('aria-current="page"');
  });

  it('counts tasks that need you, and shows no count at zero', () => {
    expect(bar('home', { tasksWaiting: 2 })).toContain('aria-label="Tasks, 2 need you"');
    expect(bar('home')).not.toContain('need you');
  });
});

describe('places in the column', () => {
  it('lists Home, My work, Workspaces, Recent, Pull requests, Work items, Circles, Calendar and Chats in that order, with you below', () => {
    expect(navLabels(column('home'), 'Places')).toEqual(['Home', 'My work', 'Workspaces', 'Recent', 'Pull requests', 'Work items', 'Circles', 'Calendar', 'Chats']);
    expect(navLabels(column('pulls', { githubConnected: false }), 'Places')).toEqual(['Workspaces', 'Recent', 'Pull requests', 'Work items', 'Circles', 'Calendar']);
    // Usage, Resources and Settings live in your menu; the column keeps only you at its foot.
    expect(navLabels(column('home'), 'Tools')).toEqual(['Account']);
    expect(column('home')).toContain('aria-haspopup="dialog"');
  });

  it('numbers the places ⌘1–⌘9 by where they sit, so a missing place moves the rest up', () => {
    expect(column('home')).toContain('aria-label="Home" aria-current="page" title="Home (⌘1)"');
    expect(column('home')).toContain('aria-label="My work" title="My work (⌘2)"');
    expect(column('home')).toContain('aria-label="Workspaces" title="Workspaces (⌘3)"');
    expect(column('home', { githubConnected: false })).toContain('aria-label="Workspaces" title="Workspaces (⌘1)"');
    expect(column('home', { googleConnected: true })).toContain('aria-label="Gmail" title="Gmail (⌘9)"');
    expect(column('home')).toContain('aria-label="Chats" title="Chats (⌘9)"');
    expect(railPlaces({ githubConnected: true, jiraConnected: true, googleConnected: true }).map(place => place.page))
      .toEqual(['home', 'work', 'workspaces', 'recent', 'pulls', 'work-items', 'teams', 'calendar', 'gmail', 'chats']);
  });

  it('names the place under a web page for its way back, and Shifting for a page with no place of its own', () => {
    const flags = { githubConnected: true, jiraConnected: false, googleConnected: false };
    expect([placeLabel('pulls', flags), placeLabel('work', flags), placeLabel('assistant', flags), placeLabel('home', { ...flags, githubConnected: false })])
      .toEqual(['Pull requests', 'My work', 'Shifting', 'Shifting']);
  });

  it('marks the place whose page shows, and none while a web page covers the app', () => {
    expect(column('teams')).toContain('aria-label="Circles" aria-current="page"');
    expect(column('recent')).toContain('aria-label="Recent" aria-current="page"');
    expect(column('workspaces')).toContain('aria-label="Workspaces" aria-current="page"');
    expect(column(null)).not.toContain('aria-current="page"');
  });

  it('lists My work with GitHub or Jira connected, and says how much of it needs you', () => {
    expect(navLabels(column('work', { githubConnected: false, jiraConnected: true }), 'Places')).toContain('My work');
    publishWorkCount(3);
    expect(column('home')).toContain('aria-label="My work, 3 need you"');
    publishWorkCount(0);
    expect(column('home')).not.toContain('need you');
  });

  it('lists Gmail only while a Google account is signed in, with no Google row of its own', () => {
    expect(navLabels(column('home'), 'Places')).not.toContain('Gmail');
    const signedIn = column('gmail', { googleConnected: true });
    // Google calendars show in the Calendar, so Gmail is the one Google place.
    expect(navLabels(signedIn, 'Places').at(-2)).toBe('Gmail');
    expect(navLabels(signedIn, 'Places')).not.toContain('Google Workspace');
    expect(signedIn).toContain('aria-label="Gmail" aria-current="page"');
  });

  it('leaves the Assistant out, since ⌘J and Home open it', () => {
    expect(column('home')).not.toContain('aria-label="Assistant');
  });
});

describe('app sidebar', () => {
  const app = render(null);
  const workspace = render(WORKSPACE);
  const settings = render(null, { settings: true });

  it('heads the work with its name, a filter behind an icon and the view menu, with no New task of its own', () => {
    for (const markup of [app, workspace, settings]) {
      expect(markup).not.toContain('Your work</span>');
      expect(markup).not.toContain('aria-label="New task"');
    }
    expect(app).not.toContain('role="tablist"');
    for (const markup of [app, workspace]) {
      expect(markup).toContain('<span class="slate-wnav-title">Work</span>');
      expect(markup).toContain('aria-label="Filter work (/)"');
      expect(markup).toContain('aria-label="View options"');
      expect(markup).not.toContain('placeholder="Filter work"');
    }
    expect(settings).not.toContain('aria-label="Filter work (/)"');
  });

  it('hides itself in place of folding to icons, and comes back from the same button in the window row or ⌃⌘S', () => {
    const bar = (hidden: boolean, fullScreen = false) => renderToStaticMarkup(
      <WindowBar fullScreen={fullScreen} folded={hidden} onToggleWorkList={vi.fn()} canGoBack={false} canGoForward onBack={vi.fn()} onForward={vi.fn()} />);
    expect(bar(false)).toContain('aria-label="Hide your work" aria-expanded="true" title="Hide your work (⌃⌘S)"');
    expect(bar(true)).toContain('aria-label="Show your work" aria-expanded="false" title="Show your work (⌃⌘S)"');
    expect(bar(true)).not.toContain('work-toggle__dot');
    for (const markup of [bar(false), bar(true)]) {
      expect(markup).toContain('aria-label="Window controls"');
      expect(markup).toContain('aria-label="Back" title="Back (⌘[)" disabled=""');
    }
    expect(bar(true, true)).not.toContain('aria-label="Window controls"');
    expect(bar(true, true)).toContain('aria-label="Show your work"');
    expect(app).not.toContain('aria-label="Window controls"');
    expect(app).not.toContain('Hide your work');
    expect(app).not.toContain('Collapse sidebar');
    expect(APP_NAVIGATION_SHORTCUTS.find(shortcut => shortcut.page === 'work-list')?.accelerator).toBe('Control+Command+S');
  });

  it('holds no places of its own', () => {
    for (const markup of [app, workspace, settings]) {
      expect(markup).not.toContain('aria-label="Places"');
      expect(markup).not.toContain('aria-label="Home"');
    }
  });

  it('names the open workspace in a switcher instead of listing its tabs', () => {
    expect(workspace).toContain('aria-label="owner/repository, switch workspace"');
    expect(workspace).toContain('aria-expanded="false"');
    expect(workspace).not.toContain('aria-label="Workspace navigation"');
  });

  it('keeps its own tabs out of settings and supplies the category nav instead', () => {
    expect(settings).toContain('aria-label="Settings navigation"');
    expect(settings).not.toContain('aria-label="Workspace navigation"');
    expect(settings).toContain('aria-label="Back to app"');
    expect(navLabels(settings, 'Settings navigation')).toContain('Jira');
    expect(navLabels(settings, 'Settings navigation')).toContain('Google Workspace');
    // What is yours comes first, under no heading; the app's settings follow under theirs.
    expect(navLabels(settings, 'Settings navigation').slice(0, 3)).toEqual(['Profile', 'Usage', 'Resources']);
    expect(settings).toContain('class="app-sidebar__me-sub">On this Mac<');
    expect(settings).not.toContain('class="app-sidebar__brand">Account<');
    expect(settings).toContain('class="app-sidebar__brand">App<');
  });

  it('renders every shape through the same row, so they share size and markup', () => {
    for (const markup of [column('home'), settings]) {
      expect(rowCount(markup)).toBeGreaterThan(2);
      // One row shape everywhere: an aria-hidden icon slot plus the collapsible label.
      expect(markup).toContain('<span aria-hidden="true">');
      expect(markup).toContain('class="app-sidebar__label"');
    }
    expect(settings).toContain('class="app-sidebar__item is-active"');
    expect(column('home')).toContain('class="app-sidebar__item is-active"');
  });

  it('shares the chrome that makes the boundary draggable', () => {
    for (const markup of [app, workspace, settings]) {
      expect(markup).toContain('class="app-sidebar__resize"');
      expect(markup).toContain('class="app-sidebar__traffic"');
    }
  });
});

describe('global pinned items', () => {
  afterEach(() => { vi.unstubAllGlobals(); });

  const pull: PinnedItem = { key: 'owner/repository#42', title: 'Fix the connector', reference: '#42', target: { kind: 'pull', repo: 'owner/repository', number: 42 } };
  const task: PinnedItem = { key: 'task:task-1', title: 'Implement the connector', target: { kind: 'task', workspaceId: 'ws-2', taskId: 'task-1' } };

  function storage() {
    const values = new Map<string, string>();
    const dispatchEvent = vi.fn();
    const setPrAttentionPinned = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('window', {
      localStorage: { getItem: (key: string) => values.get(key) ?? null, setItem: (key: string, value: string) => values.set(key, value) },
      location: { hash: '#/' },
      bridge: { setPrAttentionPinned },
      dispatchEvent,
    });
    return { values, dispatchEvent, setPrAttentionPinned };
  }

  it('retains pins across remounts and workspace navigation and removes only the unpinned item', () => {
    const { dispatchEvent, setPrAttentionPinned } = storage();
    setPinned(pull, true);
    setPinned(task, true);
    setPinned(pull, true);
    expect(loadPinned()).toEqual([pull, task]);
    expect(dispatchEvent.mock.calls.at(-1)?.[0].type).toBe(PINNED_CHANGED);
    expect(setPrAttentionPinned).toHaveBeenLastCalledWith([pull.key, task.key]);
    for (const markup of [render(null), render(WORKSPACE), render({ ...WORKSPACE, id: 'ws-2' })]) {
      expect(workTitles(markup, 'Pinned')).toEqual([pull.title, task.title]);
      expect(markup).toContain(`aria-label="More actions for ${pull.title}"`);
      expect(markup).toContain('<section class="slate-wnav-group" aria-label="Pinned"><button type="button" class="slate-wnav-ghead" aria-expanded="true">');
    }
    setPinned(pull, false);
    expect(loadPinned()).toEqual([task]);
    expect(render(null)).not.toContain(pull.title);
  });

  it('leaves Pinned out until something is pinned, and says when there is no work at all', () => {
    storage();
    const markup = render(null);
    expect(markup).not.toContain('aria-label="Pinned"');
    expect(markup).toContain('<p class="slate-wnav-empty">No work yet.</p>');
  });

  it('opens a pin as the page beside the list unless Card is chosen, and a ticket always as a card', () => {
    const { dispatchEvent, values } = storage();
    const issue: PinnedItem = { key: 'owner/repository#5', title: 'Connector issue', target: { kind: 'issue', repo: 'owner/repository', number: 5, workspaceId: 'ws-2' } };
    const jira: PinnedItem = { key: 'jira:cloud:6', title: 'Connector ticket', target: { kind: 'jira', connectionId: 'connection', cloudId: 'cloud', issueId: '6' } };
    const review: PinnedItem = { key: 'review:review-1', title: 'Local review', target: { kind: 'review', workspaceId: 'ws-3', reviewId: 'review-1' } };
    for (const opening of ['page', 'card'] as const) {
      saveWorkListOpening(opening);
      expect(values.get('shifting.work-list-opening')).toBe(opening);
      for (const item of [pull, issue, jira, task, review]) {
        setPinned(item, true);
        const restored = loadPinned().find(candidate => candidate.key === item.key);
        expect(restored).toBeDefined();
        if (restored === undefined) throw new Error('Pin was not restored');
        openPinned(restored);
        const event = dispatchEvent.mock.calls.at(-1)?.[0] as CustomEvent;
        expect(event.type).toBe(opening === 'page' && item !== jira ? OPEN_AS_PAGE : ZOOM_REFERENCE);
        expect(event.detail).toEqual(item.target.kind === 'jira' ? { ...item.target, start: false } : item.target);
        expect(window.location.hash).toBe('#/');
      }
    }
  });

  it('ignores malformed persisted pins instead of exposing a broken navigation control', () => {
    const { values } = storage();
    values.set('shifting.attention.pinned.v1', JSON.stringify([pull, { title: 'Broken' }, { ...task, target: { kind: 'task' } }]));
    expect(loadPinned()).toEqual([pull]);
    values.set('shifting.attention.pinned.v1', '{');
    expect(loadPinned()).toEqual([]);
  });
});
