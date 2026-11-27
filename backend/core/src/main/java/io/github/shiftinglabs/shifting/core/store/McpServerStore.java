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
package io.github.shiftinglabs.shifting.core.store;

import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;

import java.util.List;
import java.util.Optional;

/** Server definitions and their connection intent are saved atomically with an encrypted credential. */
public interface McpServerStore
{
    record Saved(String id, McpServerConfig config, boolean enabled, boolean hasCredential) {}

    List<Saved> list();

    Optional<String> credential(String id);

    void save(String id, McpServerConfig config, boolean enabled, Optional<String> credential);

    void delete(String id);
}
