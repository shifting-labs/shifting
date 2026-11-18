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
import { AtSign, Eye, Footprints, GitMerge, type LucideIcon } from 'lucide-react';
import type { MedalKind } from '../types';

type Look = { shape: 'coin' | 'hex' | 'shield'; icon?: LucideIcon; number?: string; rings?: number; colors: [base: string, rim: string, ink: string] };

/** The shape says the kind: a coin for a first or a count, a hexagon for a level, a shield for a story. */
const LOOKS: Record<MedalKind, Look> = {
  first: { shape: 'coin', icon: Footprints, colors: ['oklch(0.83 0.14 86)', 'oklch(0.68 0.14 72)', 'oklch(0.36 0.08 68)'] },
  merge: { shape: 'coin', icon: GitMerge, colors: ['oklch(0.70 0.14 300)', 'oklch(0.53 0.15 300)', '#ffffff'] },
  asked: { shape: 'coin', icon: AtSign, colors: ['oklch(0.73 0.14 40)', 'oklch(0.57 0.15 36)', '#ffffff'] },
  r10: { shape: 'coin', number: '10', colors: ['oklch(0.78 0.01 250)', 'oklch(0.60 0.012 250)', 'oklch(0.30 0.01 250)'] },
  r50: { shape: 'coin', number: '50', colors: ['oklch(0.70 0.13 250)', 'oklch(0.53 0.14 255)', '#ffffff'] },
  contrib: { shape: 'hex', rings: 1, colors: ['oklch(0.72 0.11 195)', 'oklch(0.55 0.11 198)', '#ffffff'] },
  regular: { shape: 'hex', rings: 2, colors: ['oklch(0.72 0.15 150)', 'oklch(0.55 0.14 150)', '#ffffff'] },
  goto: { shape: 'hex', rings: 3, colors: ['oklch(0.66 0.15 165)', 'oklch(0.47 0.12 165)', '#ffffff'] },
  story: { shape: 'shield', colors: ['oklch(0.66 0.13 275)', 'oklch(0.50 0.14 275)', '#ffffff'] },
};

export const MEDALS: Record<MedalKind, { name: string; about: string; chip: string; ink: string }> = {
  first: { name: 'First step', about: 'Your first finished work in an area.', chip: 'oklch(0.83 0.14 86)', ink: 'oklch(0.33 0.08 68)' },
  merge: { name: 'First merge', about: 'Your first change merged in an area.', chip: 'oklch(0.45 0.14 300)', ink: '#ffffff' },
  asked: { name: 'Asked here', about: 'Someone else asked you to review in an area for the first time.', chip: 'oklch(0.47 0.14 36)', ink: '#ffffff' },
  r10: { name: '10th review', about: 'Your 10th review in an area whose pull request merged.', chip: 'oklch(0.78 0.01 250)', ink: 'oklch(0.28 0.01 250)' },
  r50: { name: '50th review', about: 'Your 50th review there, counted the same way.', chip: 'oklch(0.45 0.13 255)', ink: '#ffffff' },
  contrib: { name: 'Contributor', about: 'An area’s effort over all time reached Contributor.', chip: 'oklch(0.45 0.09 198)', ink: '#ffffff' },
  regular: { name: 'Regular', about: 'An area’s effort over all time reached Regular.', chip: 'oklch(0.45 0.12 150)', ink: '#ffffff' },
  goto: { name: 'Go-to', about: 'An area’s effort over all time reached Go-to.', chip: 'oklch(0.43 0.11 165)', ink: '#ffffff' },
  story: { name: 'Story', about: 'A change with effort 9 or more keeps its story: opened, review rounds, checks fixed, merged.', chip: 'oklch(0.45 0.14 275)', ink: '#ffffff' },
};

/** The medal's own hue, for a card or chip behind it. */
export const medalHue = (kind: MedalKind) => LOOKS[kind].colors[0];

/** One medal's art at any size; 80 is the drawn size, and every part scales with it. */
export function Medal({ kind, size = 80, title }: { kind: MedalKind; size?: number; title?: string }) {
  const look = LOOKS[kind];
  const [base, rim, ink] = look.colors;
  const px = (value: number) => Math.round(value * size / 80 * 10) / 10;
  const Icon = look.icon;
  return (
    <span className={`medal is-${look.shape}`} title={title ?? MEDALS[kind].name} style={{ width: px(84), height: px(84) }}>
      {look.shape === 'coin' && <>
        <span style={{ width: px(76), height: px(76), background: rim }} />
        <span style={{ width: px(66), height: px(66), background: base }} />
        <span className="medal__line" style={{ width: px(56), height: px(56), borderWidth: Math.max(1, 1.5 * size / 80), borderColor: `color-mix(in oklab, ${ink} 30%, transparent)` }} />
        {Icon !== undefined && <span className="medal__ink" style={{ color: ink }}><Icon size={Math.round(28 * size / 80)} aria-hidden="true" /></span>}
        {look.number !== undefined && (
          <span className="medal__ink medal__count" style={{ color: ink }}>
            <Eye size={Math.max(8, Math.round(13 * size / 80))} aria-hidden="true" /><span style={{ marginTop: px(2), fontSize: px(24) }}>{look.number}</span>
          </span>
        )}
      </>}
      {look.shape === 'hex' && <>
        <span style={{ width: px(84), height: px(76), background: rim }} />
        <span style={{ width: px(72), height: px(64), background: base }} />
        <span className="medal__ink" style={{ width: px(7), height: px(7), borderRadius: '50%', background: ink }} />
        {[20, 31, 42].slice(0, look.rings).map(ring => (
          <span key={ring} className="medal__ink medal__ring" style={{ width: px(ring), height: px(ring), borderWidth: Math.max(1.2, 2 * size / 80), borderColor: ink }} />
        ))}
      </>}
      {look.shape === 'shield' && <>
        <span style={{ width: px(70), height: px(80), background: rim }} />
        <span style={{ width: px(59), height: px(68), background: base }} />
        <span className="medal__ink medal__story" style={{ color: ink, marginTop: px(-6), gap: px(5) }}>
          <GitMerge size={Math.max(8, Math.round(14 * size / 80))} aria-hidden="true" />
          <span style={{ gap: px(1.5) }}>{Array.from({ length: 9 }, (_, index) => <span key={index} style={{ width: px(3), height: px(14), background: ink }} />)}</span>
        </span>
      </>}
    </span>
  );
}
