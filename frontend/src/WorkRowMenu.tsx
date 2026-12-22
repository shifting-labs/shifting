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
import { useCallback, useEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { ExternalLink, Link } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import './css/top-bar.css';
import './css/running-tasks.css';

/** One choice in a work-list row's menu; `disabled` says why it is off. */
export type RowMenuItem = { label: string; icon: ReactNode; run: () => void; disabled?: string; destructive?: boolean } | 'separator';

/** An open row menu: what it is for, its choices, and the element it hangs from: the row's … or the row itself. */
export type OpenRowMenu = { label: string; items: RowMenuItem[]; anchor: HTMLElement };

/**
 * Shows a popover in the top layer, where the nav's scrolling list cannot cut it off, held under `anchor`. It takes focus only once shown,
 * since a hidden control cannot, and hands focus back to `anchor` before it hides, while the control that had focus is still there.
 */
export function useAnchoredPopover(popup: RefObject<HTMLElement | null>, anchor: HTMLElement | null, focus: string): void {
  useEffect(() => {
    const element = popup.current;
    if (element === null || anchor === null) return;
    anchor.style.setProperty('anchor-name', '--work-menu');
    element.showPopover();
    element.querySelector<HTMLElement>(focus)?.focus();
    return () => {
      if (element.contains(document.activeElement)) anchor.focus();
      if (element.matches(':popover-open')) element.hidePopover();
      anchor.style.removeProperty('anchor-name');
    };
  }, [popup, anchor, focus]);
}

/** A work-list row's menu, opened from its … or by right-click or Shift+F10 on the row. A press outside or Escape closes it. */
export function RowMenu({ menu, onClose }: { menu: OpenRowMenu | null; onClose: () => void }) {
  const dismiss = useCallback((event: PointerEvent | KeyboardEvent) => {
    // The … that opened it closes it with its own click.
    if (event.type === 'pointerdown' && menu?.anchor.contains(event.target as Node)) return;
    onClose();
  }, [menu, onClose]);
  const popup = usePopoverDismiss<HTMLDivElement>(dismiss, false, menu !== null);
  useAnchoredPopover(popup, menu?.anchor ?? null, '[role="menuitem"]:not([aria-disabled="true"])');
  // A closed menu keeps its items until the next opens, so the one with focus is still there to hand focus back from.
  const [last, setLast] = useState(menu);
  if (menu !== null && menu !== last) setLast(menu);
  const shown = menu ?? last;
  return <div ref={popup} className="tb-menu work-menu" role="menu" aria-label={`${shown?.label ?? 'Row'} menu`} popover="manual">
    {shown?.items.map((item, index) => item === 'separator' ? <hr key={`separator-${index}`} />
      : <button key={item.label} type="button" role="menuitem" className={item.destructive ? 'is-destructive' : undefined}
        aria-disabled={item.disabled !== undefined} title={item.disabled}
        onClick={item.disabled !== undefined ? undefined : () => { onClose(); item.run(); }}>{item.icon}{item.label}</button>)}
  </div>;
}

/** A new name, a task's unless `label` says otherwise, in a field over its row, opened from the row's menu. Enter or leaving the field saves; Escape keeps the old name. */
export function RenameField({ title, label = 'Task name', anchor, onRename, onClose }: { title: string; label?: string; anchor: HTMLElement; onRename: (title: string) => void; onClose: () => void }) {
  const popup = useRef<HTMLDivElement>(null);
  // Enter saves and closes the field, which blurs it; the flag keeps that from saving twice.
  const done = useRef(false);
  useAnchoredPopover(popup, anchor, 'input');
  const finish = (value: string | null) => {
    if (done.current) return;
    done.current = true;
    onClose();
    const next = value?.trim() ?? '';
    if (next !== '' && next !== title) onRename(next);
  };
  return <div ref={popup} className="work-rename" popover="manual">
    <input type="text" aria-label={label} defaultValue={title} onBlur={event => finish(event.currentTarget.value)}
      onKeyDown={event => {
        if (event.key !== 'Enter' && event.key !== 'Escape') return;
        event.preventDefault();
        finish(event.key === 'Enter' ? event.currentTarget.value : null);
        anchor.focus();
      }} />
  </div>;
}

/**
 * Open on the host and Copy link for an item whose address may only be known once it is asked for, such as a stored
 * pull request's. Nothing shows when there is no way to find one.
 */
export function linkItems(host: 'GitHub' | 'GitLab' | 'Jira', url: () => Promise<string | null>): RowMenuItem[] {
  return [
    { label: host === 'Jira' ? 'Open in Jira' : `Open on ${host}`, icon: <ExternalLink aria-hidden="true" />,
      run: () => { void url().then(found => { if (found !== null) void window.bridge.openInAppBrowser(found, undefined, true); }); } },
    { label: 'Copy link', icon: <Link aria-hidden="true" />, run: () => { void url().then(found => { if (found !== null) void navigator.clipboard.writeText(found); }); } },
  ];
}

/** The host a pull request or issue lives on, named the way its menu says it. */
export function hostOf(url: string | null): 'GitHub' | 'GitLab' {
  return url !== null && /gitlab/i.test(new URL(url).hostname) ? 'GitLab' : 'GitHub';
}

/** A stored pull request's address, read from what Shifting keeps, never from the host. */
export function storedPullUrl(repo: string, number: number, workspaceId?: string): () => Promise<string | null> {
  return () => window.bridge.findStoredPullRequest(repo, number, workspaceId).then(pr => pr?.htmlUrl ?? null, () => null);
}
