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
import { User } from 'lucide-react';

/** A person without a photo: Google's connector returns names and emails only, and a letter is never drawn in a circle. */
export default function PersonMark({ size = 32, label }: { size?: 20 | 24 | 32 | 36; label?: string }) {
  return <span className={`gw-person is-${size}`} role={label ? 'img' : undefined} aria-label={label} aria-hidden={label ? undefined : true}>
    <User aria-hidden="true" />
  </span>;
}
