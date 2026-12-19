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
import { createLucideIcon } from 'lucide-react';

/** Slack's mark in one color, a line icon like the others wherever one fits; the glyph is Lucide's own slack icon (ISC). */
export const SlackMark = createLucideIcon('slack', [
  ['rect', { width: '3', height: '8', x: '13', y: '2', rx: '1.5', key: 'top' }],
  ['path', { d: 'M19 8.5V10h1.5A1.5 1.5 0 1 0 19 8.5', key: 'top-dot' }],
  ['rect', { width: '3', height: '8', x: '8', y: '14', rx: '1.5', key: 'bottom' }],
  ['path', { d: 'M5 15.5V14H3.5A1.5 1.5 0 1 0 5 15.5', key: 'bottom-dot' }],
  ['rect', { width: '8', height: '3', x: '14', y: '13', rx: '1.5', key: 'right' }],
  ['path', { d: 'M15.5 19H14v1.5a1.5 1.5 0 1 0 1.5-1.5', key: 'right-dot' }],
  ['rect', { width: '8', height: '3', x: '2', y: '8', rx: '1.5', key: 'left' }],
  ['path', { d: 'M8.5 5H10V3.5A1.5 1.5 0 1 0 8.5 5', key: 'left-dot' }],
]);
