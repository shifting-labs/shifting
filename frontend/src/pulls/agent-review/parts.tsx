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
import { CircleAlert, CircleMinus, Lock, OctagonAlert, TriangleAlert, type LucideIcon } from 'lucide-react';
import { useCallback, useState, type ReactNode } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';

export type TileTone = 'info' | 'ok' | 'bad' | 'warn' | 'orange' | 'neutral';

/** A small tinted square with an icon: how a state or a kind shows, in place of a coloured line or border. */
export function Tile({ tone, size, title, children }: { tone: TileTone; size?: 'sm' | 'lg'; title?: string; children: ReactNode }) {
  return <span className={`sm-tile is-${tone}${size === undefined ? '' : ` is-${size}`}`} title={title}>{children}</span>;
}

export const SEVERITIES = ['Critical', 'High', 'Medium', 'Low'] as const;
export type Severity = typeof SEVERITIES[number];

const SEVERITY_LOOK: Record<Severity, { tone: TileTone; icon: LucideIcon }> = {
  Critical: { tone: 'bad', icon: OctagonAlert },
  High: { tone: 'orange', icon: TriangleAlert },
  Medium: { tone: 'warn', icon: CircleAlert },
  Low: { tone: 'neutral', icon: CircleMinus },
};

/** A finding's severity, read loosely: anything unnamed counts as Low. */
export function severityOf(value: string | null): Severity {
  return SEVERITIES.find(severity => severity.toLowerCase() === (value ?? '').toLowerCase()) ?? 'Low';
}

export function SeverityTile({ severity, quiet = false, title }: { severity: Severity; quiet?: boolean; title?: string }) {
  const { tone, icon: Icon } = SEVERITY_LOOK[severity];
  return <Tile tone={quiet ? 'neutral' : tone} size="sm" title={title ?? `${severity} severity`}><Icon size={11} strokeWidth={1.75} aria-hidden="true" /></Tile>;
}

/** Nothing in a review reaches GitHub without a click; every review surface says so. */
export function LocalNote() {
  return <span className="sm-local" title="Nothing reaches GitHub until you click Post or submit your review">
    <Lock size={12} strokeWidth={1.5} aria-hidden="true" />Local<span className="sm-local__more"> · never posted</span>
  </span>;
}

/** A button with a menu hanging from it; the menu closes on a pick, an outside press or Escape. */
export function MenuButton({ button, label, title, up = false, left = false, width, disabled = false, onOpen, children }: {
  /** The button's class and content. */
  button: { className: string; content: ReactNode };
  label?: string;
  title?: string;
  /** Opens above the button, as at the foot of a card. */
  up?: boolean;
  /** Hangs from the button's left edge. */
  left?: boolean;
  width?: number;
  disabled?: boolean;
  onOpen?: () => void;
  children: (close: () => void) => ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const close = useCallback(() => setOpen(false), []);
  const menu = usePopoverDismiss(close, true, open);
  return <span className="sm-menu-host">
    <button type="button" className={button.className} aria-label={label} title={title} aria-haspopup="menu" aria-expanded={open} disabled={disabled}
      onClick={() => { if (!open) onOpen?.(); setOpen(!open); }}>{button.content}</button>
    {open && <div ref={menu} className={`sm-menu${up ? ' is-up' : ''}${left ? ' is-left' : ''}`} role="menu" style={width === undefined ? undefined : { width }}>
      {children(close)}
    </div>}
  </span>;
}
