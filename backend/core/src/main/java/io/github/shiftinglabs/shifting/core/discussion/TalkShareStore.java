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
package io.github.shiftinglabs.shifting.core.discussion;

import java.util.List;
import java.util.Optional;

/** The copies of one agent's talk that the other was given. A saved copy is never changed. */
public interface TalkShareStore
{
    /** Saves a copy, or returns the one its question already has. */
    TalkShare insertOrGet(TalkShare share);

    Optional<TalkShare> find(String id);

    /** Every copy saved for one task's agent, oldest first. */
    List<TalkShare> listByTask(String taskId);
}
