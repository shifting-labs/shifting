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
package io.github.shiftinglabs.shifting.app.composer;

import java.time.Instant;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * One item a composer's pr:, issue:, jira: or work: list offers.
 *
 * @param number what names it beside its title: "#12", a Jira key, or empty for a work item
 * @param where the repository or Jira project it belongs to
 */
public record ComposerItem(String ref, String title, Optional<String> number, String where, Instant at)
{
    public ComposerItem
    {
        requireNonNull(ref, "ref is null");
        requireNonNull(title, "title is null");
        requireNonNull(number, "number is null");
        requireNonNull(where, "where is null");
        requireNonNull(at, "at is null");
    }
}
