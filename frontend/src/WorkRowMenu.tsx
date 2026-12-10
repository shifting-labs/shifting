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
import { useCallback, useEffect, useRef, useState, type KeyboardEvent, type MouseEvent, type ReactNode, type RefObject } from 'react';
import { Ellipsis, ExternalLink, Link } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';

/** One choice in a work-list row's menu; `disabled` says why it is off. */
export type RowMenuItem = { label: string; icon: ReactNode; run: () => void; disabled?: string; destructive?: boolean } | 'separator';

/** Whether a row's menu is open; right-click and Shift+F10 on the row open the same menu as its ⋯ button. */
export function useRowMenu() {
  const [open, setOpen] = useState(false);
  const fromRow = (event: MouseEvent | KeyboardEvent) => { event.preventDefault(); setOpen(true); };
  return {
    open,
    setOpen,
    rowProps: {
      onContextMenu: fromRow,
      onKeyDown: (event: KeyboardEvent) => { if (event.key === 'ContextMenu' || event.shiftKey && event.key === 'F10') fromRow(event); },
    },
  };
}

/** A work-list row's ⋯ button and its menu. The menu takes focus while open and hands it back to ⋯ when it closes. */
export function RowMenu({ label, items, open, onOpenChange, className = '' }: {
  label: string;
  items: RowMenuItem[];
  open: boolean;
  onOpenChange: (open: boolean) => void;
  className?: string;
}) {
  const close = useCallback(() => onOpenChange(false), [onOpenChange]);
  const menu = usePopoverDismiss<HTMLDivElement>(close, true, open);
  const trigger = useRef<HTMLButtonElement>(null);
  // Before the menu leaves the top layer, so the item that had focus is still there to give it back.
  useEffect(() => {
    if (open) menu.current?.querySelector<HTMLElement>('[role="menuitem"]:not([aria-disabled="true"])')?.focus();
    else if (menu.current?.contains(document.activeElement)) trigger.current?.focus();
  }, [menu, open]);
  useTopLayer(menu, open);
  return <span className={`task-row__menu-host ${className}`.trim()}>
    <button ref={trigger} type="button" className="task-row__menu" aria-haspopup="menu" aria-expanded={open} aria-label={`More for ${label}`} title="More"
      onClick={() => onOpenChange(!open)}><Ellipsis aria-hidden="true" /></button>
    <div ref={menu} className="tb-menu task-row__popup" role="menu" aria-label={`${label} menu`} popover="manual">
      {items.map((item, index) => item === 'separator' ? <hr key={`separator-${index}`} />
        : <button key={item.label} type="button" role="menuitem" className={item.destructive ? 'is-destructive' : undefined}
          aria-disabled={item.disabled !== undefined} title={item.disabled}
          onClick={item.disabled !== undefined ? undefined : () => { onOpenChange(false); item.run(); }}>{item.icon}{item.label}</button>)}
    </div>
  </span>;
}

/** Lifts an open menu into the top layer, where the sidebar's scrolling list cannot cut it off. */
export function useTopLayer(menu: RefObject<HTMLElement | null>, open: boolean) {
  useEffect(() => { menu.current?.togglePopover(open); }, [menu, open]);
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
