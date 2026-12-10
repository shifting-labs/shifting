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
import { Cloud } from 'lucide-react';

/** A task host's mark, as the iPhone draws it: a cloud on a filled tile. A bare cloud would read as iCloud. */
export function CloudMark({ size = 16 }: { size?: 16 | 32 }) {
  return <span className={`cloud-mark is-${size}`} aria-hidden="true"><Cloud size={size === 32 ? 16 : 11} /></span>;
}
