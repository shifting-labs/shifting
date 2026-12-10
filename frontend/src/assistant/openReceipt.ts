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
import { openSummary } from '../calendar/report';
import { openTarget } from '../home/TodayList';
import type { AssistantReceiptDto } from '../types';
import { receiptPlace } from './model';

/** Opens where a receipt points: a calendar summary, an app page through `onPage`, or else the item it acted on. */
export function openReceipt(receipt: AssistantReceiptDto, onPage: (hash: string) => void = hash => { window.location.hash = hash; }): void {
  const place = receiptPlace(receipt);
  if (place === null) return;
  if ('summary' in place) openSummary(...place.summary);
  else if ('hash' in place) onPage(place.hash);
  else openTarget(place.target);
}
