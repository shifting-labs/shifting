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
import type { ComponentProps } from 'react';
import { cn } from 'cn';

const DOTS = {
  gray: 'bg-label-gray',
  blue: 'bg-label-blue',
  green: 'bg-label-green',
  amber: 'bg-label-amber',
  red: 'bg-label-red',
  purple: 'bg-label-purple',
  pink: 'bg-label-pink',
  teal: 'bg-label-teal',
};

export type LabelColor = keyof typeof DOTS;

/** A repository label: its text carries the meaning and the dot helps scanning. */
export function LabelChip({ color = 'gray', size = 'default', className, children, ...props }:
  ComponentProps<'span'> & { color?: LabelColor; size?: 'default' | 'sm' }) {
  return (
    <span data-slot="label-chip" data-color={color}
      className={cn('inline-flex items-center rounded-full border bg-background font-medium text-foreground',
        size === 'sm' ? 'h-5 gap-1.5 px-2 text-xs' : 'h-7 gap-2 px-3 text-sm', className)}
      {...props}>
      <span aria-hidden className={cn('rounded-full', size === 'sm' ? 'size-2' : 'size-2.5', DOTS[color])} />{children}
    </span>
  );
}

/** The label color nearest a provider's hex color, by hue; a color with almost none is gray. */
export function nearestLabelColor(hex: string | null | undefined): LabelColor {
  const channels = /^#?([\da-f]{2})([\da-f]{2})([\da-f]{2})$/i.exec(hex ?? '');
  if (channels === null) return 'gray';
  const [red, green, blue] = channels.slice(1).map(channel => parseInt(channel, 16));
  const strongest = Math.max(red, green, blue);
  const chroma = strongest - Math.min(red, green, blue);
  if (chroma < 20) return 'gray';
  const sector = strongest === red ? (green - blue) / chroma : strongest === green ? 2 + (blue - red) / chroma : 4 + (red - green) / chroma;
  const hue = (sector * 60 + 360) % 360;
  // Where the nearest label token changes, measured by OKLCH hue against Slate's tokens.
  if (hue < 23 || hue >= 345) return 'red';
  if (hue < 64) return 'amber';
  if (hue < 163) return 'green';
  if (hue < 195) return 'teal';
  if (hue < 242) return 'blue';
  return hue < 296 ? 'purple' : 'pink';
}
